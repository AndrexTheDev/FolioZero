package dev.foliozero.vlm

import android.content.Context
import android.os.Debug
import dev.foliozero.engine.EngineCapabilities
import dev.foliozero.engine.EngineProgress
import dev.foliozero.engine.OcrEngine
import dev.foliozero.engine.OcrOptions
import dev.foliozero.engine.OcrResult
import dev.foliozero.engine.PageImageRef
import dev.foliozero.engine.ProgressBus
import dev.foliozero.model.OcrEngineId
import dev.foliozero.model.TextLine
import dev.foliozero.model.TextRegion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Native-Brücke zu llama.cpp / libmtmd (GGUF + mmproj).
 *
 * Die eigentliche JNI-Implementierung (Kandidat: kotlinllamacpp, MIT,
 * mit FD-Passing, `useMmap`-Parameter seit 0.5.2 und multimodaler
 * Unterstützung laut upstream README) wird in Phase 4 auf dem Gerät
 * verdrahtet — siehe docs/DEVICE_TEST_CHECKLIST.md, Schritt V1–V6.
 * Diese Schnittstelle kapselt die benötigten Fähigkeiten so, dass die
 * Engine-Logik (Streaming, Abbruch, RAM-Guard, Cleanup) hier vollständig
 * und ohne Native-Lib getestet werden kann.
 */
interface LlamaNativeBridge {
    /**
     * Lädt Textmodell + Vision-Projektor.
     * @param useMmap true = Datei per mmap öffnen (Fallback, wenn der
     *   FD-Lese-Pfad unter Scoped Storage scheitert; umgekehrt Default
     *   der Android-Bindings ist der FD-Pfad).
     * @param threads CPU-Threads (arm64); 0 = Engine entscheidet.
     * @throws LlamaLoadException mit lesbarer Ursache (kein blinder Fehlercode).
     */
    fun load(
        textModelPath: String,
        mmprojPath: String?,
        contextLength: Int,
        threads: Int,
        useMmap: Boolean,
    )

    /**
     * Generiert Text zu einem Bild. [onToken] wird pro dekodiertem Token
     * aufgerufen; Rückgabe false stoppt die Generierung sauber
     * (Cooperative Stop). [options] enthält Temperatur/Repeat-Penalty.
     */
    fun generate(
        imagePath: String,
        prompt: String,
        options: OcrOptions,
        onToken: (String) -> Boolean,
    )

    /** Gibt alle nativen Ressourcen frei (idempotent aufrufen dürfen). */
    fun close()
}

class LlamaLoadException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Reine RAM-Schätzung + Guard (JVM-testbar).
 *
 * Schätzung = Textmodell + mmproj + KV-Cache. Letzterer hängt stark von
 * Kontextlänge/Modell ab; hier konservativ: ctxTokens × [bytesPerToken]
 * (Default 128 KiB/Token als grobe Obergrenze für 1B-Qwen3-Architektur,
 * **TODO (Gerät): durch echte Messung anpassen**).
 */
object RamGuard {
    const val DEFAULT_BYTES_PER_TOKEN: Long = 128L * 1024

    fun estimateBytes(
        textModelBytes: Long,
        mmprojBytes: Long,
        contextTokens: Int,
        bytesPerToken: Long = DEFAULT_BYTES_PER_TOKEN,
    ): Long = textModelBytes + mmprojBytes + bytesPerToken * contextTokens

    data class Verdict(val ok: Boolean, val estimatedBytes: Long, val reason: String)

    fun check(
        estimatedBytes: Long,
        deviceTotalRamBytes: Long,
        maxFractionOfRam: Double = 0.65,
    ): Verdict {
        val limit = (deviceTotalRamBytes * maxFractionOfRam).toLong()
        return if (estimatedBytes <= limit) {
            Verdict(true, estimatedBytes, "OK (${estimatedBytes / 1_000_000} MB <= $limit)")
        } else {
            Verdict(
                false, estimatedBytes,
                "Zu wenig RAM: Schätzung ${estimatedBytes / 1_000_000} MB > Limit " +
                    "${limit / 1_000_000} MB (${(maxFractionOfRam * 100).toInt()} % von " +
                    "${deviceTotalRamBytes / 1_000_000} MB). Weniger contextLength oder kleineres Modell!",
            )
        }
    }
}

/** Streaming-Hub: Token für Token in den Progress-Flow; Stopp-Flag für native Seite. */
class TokenStreamHub {
    private val bus = ProgressBus()
    val flow: Flow<EngineProgress> get() = bus.flow

    @Volatile
    var stopRequested: Boolean = false
        private set

    fun requestStop() { stopRequested = true }
    fun resetStop() { stopRequested = false }

    fun emit(event: EngineProgress) = bus.emit(event)

    /** Callback für die Native-Bridge: gibt false zurück, wenn gestoppt/abgebrochen. */
    fun onToken(text: String, index: Int): Boolean {
        if (stopRequested) return false
        bus.emit(EngineProgress.Token(text, index))
        return true
    }
}

/**
 * Ganzseiten-HTR über llama.cpp/libmtmd (Stufe 2).
 *
 * - Bild allein (leerer Prompt) ist der trainierte Modus der
 *   Kurrent/LightOnOCR-HGH-Modelle; ein Text-Prompt wird für diese
 *   Modelle bewusst **nicht** gesetzt (sonst Out-of-Distribution).
 * - useMmap-Fallback: Schlägt das Laden mit dem FD-Pfad fehl, wird
 *   einmal mit useMmap=true wiederholt.
 * - RAM-Guard vor dem Laden (graceful degradation: klare Meldung statt OOM-Kill).
 * - Ressourcen werden in `finally` freigegeben; Cancellation setzt das
 *   Stop-Flag (native Generierung beendet sich beim nächsten Token).
 *
 * Die Bridge wird per Konstruktor injiziert (Tests: FakeBridge/FakeVlmEngine).
 */
class LlamaVlmEngine(
    private val textModelPath: String,
    private val mmprojPath: String?,
    private val textModelBytes: Long,
    private val mmprojBytes: Long,
    private val bridgeFactory: () -> LlamaNativeBridge,
    private val deviceTotalRamBytes: () -> Long,
    private val modelDisplayName: String = "GGUF (llama.cpp)",
) : OcrEngine {

    override val id: OcrEngineId = OcrEngineId.LLAMA_CPP_VLM

    override val capabilities = EngineCapabilities(
        supportsPageLevel = true,
        supportsLineBoxes = false,
        supportsWordBoxes = false,
        supportsWordConfidence = false,
        streamsTokens = true,
        approxRamBytes = textModelBytes + mmprojBytes,
    )

    private val hub = TokenStreamHub()
    override fun progress(): Flow<EngineProgress> = hub.flow

    /** Für Diagnostics/Tests: aktuelle native Heap-Belegung (PS·Heap, geräteabhängig). */
    fun nativeHeapUsedBytes(): Long = Debug.getNativeHeapAllocatedSize()

    override suspend fun recognize(image: PageImageRef, options: OcrOptions): OcrResult =
        withContext(Dispatchers.Default) {
            val start = System.nanoTime()
            hub.resetStop()
            busPreparing()

            val contextLength = estimateContext(options)
            val estimated = RamGuard.estimateBytes(textModelBytes, mmprojBytes, contextLength)
            val verdict = RamGuard.check(estimated, deviceTotalRamBytes())
            if (!verdict.ok) {
                hub.emit(EngineProgress.Failed(verdict.reason))
                throw IllegalStateException(verdict.reason)
            }

            val bridge = bridgeFactory()
            var loaded = false
            try {
                loadWithMmapFallback(bridge, options, contextLength)
                loaded = true
                hub.emit(EngineProgress.EncodingImage)
                val text = StringBuilder()
                var tokenIndex = 0
                bridge.generate(image.filePath, prompt = "", options = options) { fragment ->
                    coroutineContext.ensureActive()
                    tokenIndex++
                    text.append(fragment)
                    hub.onToken(fragment, tokenIndex)
                }
                val elapsed = (System.nanoTime() - start) / 1_000_000
                hub.emit(EngineProgress.Done(elapsed))
                val lines = text.toString().trim().lines().filter { it.isNotBlank() }
                OcrResult(
                    engineId = id,
                    regions = if (lines.isEmpty()) emptyList() else listOf(
                        TextRegion(lines = lines.map { TextLine(text = it) }),
                    ),
                    durationMs = elapsed,
                    modelName = modelDisplayName,
                    warnings = listOf(
                        "VLM-Entwurf: jede Zeile gegen das Scanbild prüfen (keine Edition).",
                    ),
                )
            } catch (cancelled: CancellationException) {
                hub.requestStop()
                throw cancelled
            } catch (t: Throwable) {
                if (!loaded) {
                    hub.emit(EngineProgress.Failed("Modell laden fehlgeschlagen: ${t.message}", t))
                }
                throw t
            } finally {
                try {
                    bridge.close()
                } catch (_: Throwable) {
                    // Cleanup darf den eigentlichen Fehler nicht verdecken.
                }
            }
        }

    private fun busPreparing() = hub.emit(EngineProgress.Preparing(modelDisplayName))

    private fun loadWithMmapFallback(bridge: LlamaNativeBridge, options: OcrOptions, contextLength: Int) {
        val threads = if (options.threads > 0) options.threads else 4
        try {
            bridge.load(textModelPath, mmprojPath, contextLength, threads, useMmap = false)
        } catch (first: LlamaLoadException) {
            // Zweiter Versuch: mmap-Pfad (in Android-Bindings dokumentiert als
            // Alternative, wenn der FD-Lesepfad fehlschlägt).
            try {
                bridge.load(textModelPath, mmprojPath, contextLength, threads, useMmap = true)
            } catch (second: LlamaLoadException) {
                throw LlamaLoadException(
                    "Laden fehlgeschlagen (FD: ${first.message}; mmap: ${second.message})",
                    second,
                )
            }
        }
    }

    private fun estimateContext(options: OcrOptions): Int {
        // Bildtokens (≈1,5k bei 1540 px) + max. Ausgabetokens + Reserve.
        val imageTokens = 2048
        return (imageTokens + options.maxNewTokens + 512).coerceIn(2048, 16384)
    }

    companion object {
        /** Bequemer Factory für die App (RAM via ActivityManager). */
        fun create(context: Context, textModelPath: String, mmprojPath: String?, bridgeFactory: () -> LlamaNativeBridge): LlamaVlmEngine {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val memInfo = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            val textBytes = java.io.File(textModelPath).length()
            val mmBytes = mmprojPath?.let { java.io.File(it).length() } ?: 0L
            return LlamaVlmEngine(
                textModelPath = textModelPath,
                mmprojPath = mmprojPath,
                textModelBytes = textBytes,
                mmprojBytes = mmBytes,
                bridgeFactory = bridgeFactory,
                deviceTotalRamBytes = { memInfo.totalMem },
                modelDisplayName = java.io.File(textModelPath).name,
            )
        }
    }
}
