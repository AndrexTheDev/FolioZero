package dev.foliozero.vlm

import dev.foliozero.engine.EngineProgress
import dev.foliozero.engine.OcrOptions
import dev.foliozero.engine.OcrResult
import dev.foliozero.engine.OcrEngine
import dev.foliozero.engine.PageImageRef
import dev.foliozero.engine.ProgressBus
import dev.foliozero.model.OcrEngineId
import dev.foliozero.model.TextLine
import dev.foliozero.model.TextRegion
import dev.foliozero.engine.EngineCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlin.coroutines.coroutineContext

/**
 * Deterministische VLM-Fixture: emittiert Token für Token über den
 * Progress-Flow und liefert am Ende Zeilen (wie ein Ganzseiten-VLM:
 * eine Region, keine Geometrie). Respektiert Cancellation + Stop.
 * Für UI-Demos/Tests ohne GGUF-Dateien (1,5 GB) gedacht.
 */
class FakeVlmEngine(
    private val fixtureText: String = DEFAULT_TEXT,
    private val tokenDelayMs: Long = 0,
) : OcrEngine {

    override val id: OcrEngineId = OcrEngineId.LLAMA_CPP_VLM
    override val capabilities = EngineCapabilities(
        supportsPageLevel = true,
        supportsLineBoxes = false,
        supportsWordBoxes = false,
        supportsWordConfidence = false,
        streamsTokens = true,
        approxRamBytes = 2_200_000_000,
    )

    private val bus = ProgressBus()
    override fun progress(): Flow<EngineProgress> = bus.flow

    override suspend fun recognize(image: PageImageRef, options: OcrOptions): OcrResult {
        val start = System.nanoTime()
        bus.emit(EngineProgress.Preparing("Fake-VLM"))
        bus.emit(EngineProgress.EncodingImage)
        val tokens = fixtureText.split(Regex("(?<=\\s)")).filter { it.isNotEmpty() }
        val accumulated = StringBuilder()
        tokens.forEachIndexed { i, token ->
            coroutineContext.ensureActive()
            if (tokenDelayMs > 0) delay(tokenDelayMs)
            accumulated.append(token)
            bus.emit(EngineProgress.Token(token, i + 1))
        }
        val elapsed = (System.nanoTime() - start) / 1_000_000
        bus.emit(EngineProgress.Done(elapsed))
        val lines = accumulated.toString().trim().lines().filter { it.isNotBlank() }
        return OcrResult(
            engineId = id,
            regions = listOf(TextRegion(lines = lines.map { TextLine(text = it) })),
            durationMs = elapsed,
            modelName = "fake-vlm-fixture",
        )
    }

    companion object {
        const val DEFAULT_TEXT: String =
            "Im ſiefigen Amte wurde verzeichnet,\n" +
                "daß der Bauer ſeine Steuer am 12. Octobris entrichtet habe.\n" +
                "[unleserlich] gez. Hans Müller"
    }
}

/** Test-Bridge: zeichnet Aufrufe auf, simuliert Token-Streaming und Load-Fehler. */
class RecordingBridge(
    private val failFirstLoadWithFdPath: Boolean = false,
    private val generatedText: String = FakeVlmEngine.DEFAULT_TEXT,
) : LlamaNativeBridge {

    val loadCalls = mutableListOf<LoadCall>()
    var closed: Boolean = false
        private set
    var tokensEmitted: Int = 0
        private set

    data class LoadCall(val useMmap: Boolean, val contextLength: Int, val threads: Int)

    override fun load(textModelPath: String, mmprojPath: String?, contextLength: Int, threads: Int, useMmap: Boolean) {
        loadCalls += LoadCall(useMmap, contextLength, threads)
        if (failFirstLoadWithFdPath && !useMmap) {
            throw LlamaLoadException("simulierter FD-Fehler (Scoped Storage)")
        }
    }

    override fun generate(
        imagePath: String,
        prompt: String,
        options: OcrOptions,
        onToken: (String) -> Boolean,
    ) {
        val tokens = generatedText.split(Regex("(?<=\\s)")).filter { it.isNotEmpty() }
        for (token in tokens) {
            tokensEmitted++
            if (!onToken(token)) return // kooperativer Stopp
        }
    }

    override fun close() {
        closed = true
    }
}
