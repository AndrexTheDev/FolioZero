package dev.foliozero.engine

import dev.foliozero.model.BoundingBox
import dev.foliozero.model.OcrEngineId
import dev.foliozero.model.TextLine
import dev.foliozero.model.TextRegion
import dev.foliozero.model.TextWord
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Deterministische Fixture-Engine für Tests, UI-Demos und CI ohne Modelle.
 *
 * Emuliert eine Zeilen-Engine mit Boxen/Konfidenzen und stößt
 * [EngineProgress]-Events aus. Der Text enthält bewusst historisches
 * langes ſ, damit Editor/Normalisierung/Exporte realistisch geprüft werden.
 * In der Produktion wird diese Engine nie als „echte" Erkennung angeboten.
 */
class FakeOcrEngine(
    private val simulatedLines: List<String> = DEFAULT_LINES,
    private val perLineDelayMs: Long = 0,
) : OcrEngine {

    override val id: OcrEngineId = OcrEngineId.FAKE_FIXTURE

    override val capabilities = EngineCapabilities(
        supportsPageLevel = false,
        supportsLineBoxes = true,
        supportsWordBoxes = true,
        supportsWordConfidence = true,
        streamsTokens = true,
        approxRamBytes = 0,
    )

    private val bus = ProgressBus()
    override fun progress(): kotlinx.coroutines.flow.Flow<EngineProgress> = bus.flow

    override suspend fun recognize(image: PageImageRef, options: OcrOptions): OcrResult {
        val start = System.nanoTime()
        bus.emit(EngineProgress.Preparing("fixture"))
        val width = if (image.width > 0) image.width else 2480
        val height = if (image.height > 0) image.height else 3508

        val lines = mutableListOf<TextLine>()
        simulatedLines.forEachIndexed { index, text ->
            coroutineContext.ensureActive()
            if (perLineDelayMs > 0) delay(perLineDelayMs)
            val top = (height * 0.08 + index * height * 0.045).toInt()
            val lineBox = BoundingBox(left = (width * 0.1).toInt(), top = top, right = (width * 0.9).toInt(), bottom = top + 40)
            val words = text.split(' ').filter { it.isNotEmpty() }.map { word ->
                TextWord(text = word, boundingBox = lineBox, confidence = 0.95f)
            }
            lines += TextLine(
                text = text,
                polygon = lineBox.toPolygon(),
                baseline = lineBox.toPolygon().take(2),
                words = words,
                confidence = 0.95f,
            )
            bus.emit(EngineProgress.Token(text + "\n", index + 1))
            bus.emit(EngineProgress.DecodedLines(index + 1, simulatedLines.size))
        }
        val elapsed = (System.nanoTime() - start) / 1_000_000
        bus.emit(EngineProgress.Done(elapsed))
        return OcrResult(
            engineId = id,
            regions = listOf(TextRegion(polygon = listOf(
                dev.foliozero.model.Point(0, 0),
                dev.foliozero.model.Point(width, 0),
                dev.foliozero.model.Point(width, height),
                dev.foliozero.model.Point(0, height),
            ), lines = lines)),
            durationMs = elapsed,
            modelName = "fake-fixture-v1",
            warnings = listOf("Fixture-Engine: kein echtes Modell geladen."),
        )
    }

    companion object {
        val DEFAULT_LINES = listOf(
            "Im ſiefigen Amte zu Nürnberg",
            "wurde am 12. Octobris verzeichnet,",
            "daß der Bauer ſeine Steuer entrichtet [unleserlich] habe.",
        )
    }
}
