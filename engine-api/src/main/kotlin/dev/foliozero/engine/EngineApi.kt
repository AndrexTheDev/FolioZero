package dev.foliozero.engine

import dev.foliozero.model.OcrEngineId
import dev.foliozero.model.TextRegion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/**
 * Einheitliche Engine-Schnittstelle (Stufe 1 + Stufe 2 + Bridge).
 *
 * Verträge:
 * - [recognize] ist ein suspending Aufruf und respektiert Cancellation:
 *   wirft CancellationException durch, wenn der Coroutine-Kontext abgebrochen
 *   wird; native Ressourcen werden in `finally`/`use` freigegeben.
 * - Streaming-Ausgabe (VLM-Token, Fortschritt) läuft über [EngineProgress];
 *   langsame Sammler dürfen Events verlieren statt Rückstau zu erzeugen
 *   (BufferOverflow.DROP_OLDEST) — der finale [OcrResult] ist maßgeblich.
 * - Keine Engine sendet Netzwerkverkehr (Ausnahme: explizite Bridge-Engine).
 */
interface OcrEngine {
    val id: OcrEngineId
    val capabilities: EngineCapabilities

    /** Fortschritt + (bei VLMs) Token für Token. */
    fun progress(): Flow<EngineProgress>

    /**
     * Erkennt eine Seite. @param image app-private Bilddatei (JPEG/PNG/PNM o. ä.,
     * je nach Engine) — Engines erhalten bewusst Pfade statt content:// URIs,
     * weil native Bibliotheken (Mmap/FD) sonst Scoped-Storage-Sonderpfade
     * brauchen (siehe useMmap-Fallback in :engine-vlm-htr).
     */
    suspend fun recognize(image: PageImageRef, options: OcrOptions): OcrResult
}

data class PageImageRef(
    val filePath: String,
    val width: Int = 0,
    val height: Int = 0,
)

data class EngineCapabilities(
    val supportsPageLevel: Boolean = false,
    val supportsLineBoxes: Boolean = false,
    val supportsWordBoxes: Boolean = false,
    val supportsWordConfidence: Boolean = false,
    val streamsTokens: Boolean = false,
    /** Von der Engine grob geschätzter RAM-Bedarf in Byte (0 = unbekannt). */
    val approxRamBytes: Long = 0,
)

enum class ScriptPreset {
    MODERN_PRINT,        // „Schnell – Moderner Druck"
    HISTORIC_FRAKTUR,    // „Historische Fraktur"
    KURRENT_PAGE,        // „Kurrent / Sütterlin – Ganzseite" (VLM)
    CUSTOM_MODEL,        // „Eigenes Modell / GGUF"
}

data class OcrOptions(
    val preset: ScriptPreset = ScriptPreset.MODERN_PRINT,
    /** Sprach-Hinweise, z. B. ["deu"], ["deu","script/Fraktur"], ["en"]. */
    val languages: List<String> = listOf("deu"),
    /** 0 = Engine-Default (meist: sinnvolle Kernzahl, VLM: 4). */
    val threads: Int = 0,
    /** Harte Zeitgrenze pro Seite in ms; 0 = kein Limit. */
    val timeoutMs: Long = 0,
    /** Nur für VLMs: max. zu generierende Tokens pro Seite (Default 4096). */
    val maxNewTokens: Int = 4096,
    /** Nur für VLMs: Repetition Penalty (Kurrent-Karte: 1.1, Fenster 20). */
    val repetitionPenalty: Float = 1.1f,
    val repetitionPenaltyWindow: Int = 20,
    val temperature: Float = 0f,
)

sealed interface EngineProgress {
    data class Preparing(val message: String = "") : EngineProgress
    /** Bild wurde vom Vision-Encoder verarbeitet (VLM) bzw. Detektion läuft. */
    data object EncodingImage : EngineProgress
    /** Ein dekodiertes Token (nur VLM). [text] ist ein Fragment, kein Wort. */
    data class Token(val text: String, val tokensEmitted: Int) : EngineProgress
    data class DecodedLines(val linesDone: Int, val linesTotal: Int) : EngineProgress
    data class Done(val durationMs: Long) : EngineProgress
    data class Failed(val message: String, val cause: Throwable? = null) : EngineProgress
}

data class OcrResult(
    val engineId: OcrEngineId,
    /** Regionen in Leserichtung; bei VLMs typisch eine Region ohne Geometrie. */
    val regions: List<TextRegion> = emptyList(),
    val durationMs: Long = 0,
    /** Vom Nutzer/Anbieter gesetztes Modell (Diagnostics-Seite). */
    val modelName: String? = null,
    val warnings: List<String> = emptyList(),
) {
    /** Gesamttext diplomatisch (Zeilen mit \n verbunden). */
    val plainText: String get() = regions.flatMap { it.lines }.joinToString("\n") { it.text }
}

/** Einfacher [kotlinx.coroutines.flow.SharedFlow]-basierter Progress-Bus. */
class ProgressBus {
    val flow = MutableSharedFlow<EngineProgress>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    fun emit(event: EngineProgress) {
        flow.tryEmit(event)
    }
}

/**
 * Startet [block] in [scope] und bricht ihn sauber ab, wenn der Aufrufer
 * den zurückgegebenen Job abbricht. Kapselt die sonst leicht vergessene
 * Regel: CancellationException wird **nicht** geschluckt.
 */
fun CoroutineScope.launchCancellable(block: suspend () -> Unit): Job =
    launch {
        try {
            block()
        } catch (cancellation: CancellationException) {
            throw cancellation
        }
    }

/** Kleine Helfer für Engines: aktive-Zeit-Prüfung für Timeouts. */
suspend fun checkDeadline(startNanos: Long, timeoutMs: Long) {
    if (timeoutMs > 0) {
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000
        if (elapsedMs > timeoutMs) {
            throw CancellationException("Engine-Timeout nach ${elapsedMs}ms (Limit ${timeoutMs}ms)")
        }
    }
}

suspend fun Flow<EngineProgress>.consumeAll() {
    collect { }
}
