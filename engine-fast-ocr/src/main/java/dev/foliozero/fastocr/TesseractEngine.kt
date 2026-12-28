package dev.foliozero.fastocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.googlecode.tesseract.android.TessBaseAPI
import dev.foliozero.engine.EngineCapabilities
import dev.foliozero.engine.EngineProgress
import dev.foliozero.engine.OcrEngine
import dev.foliozero.engine.OcrOptions
import dev.foliozero.engine.OcrResult
import dev.foliozero.engine.PageImageRef
import dev.foliozero.engine.ProgressBus
import dev.foliozero.model.BoundingBox
import dev.foliozero.model.OcrEngineId
import dev.foliozero.model.TextLine
import dev.foliozero.model.TextRegion
import dev.foliozero.model.TextWord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Tesseract-Engine über Tesseract4Android (cz.adaptech, Apache-2.0).
 *
 * Stärke: gedruckte Fraktur (`script/Fraktur.traineddata`) und klassische
 * Druckseiten mit Silbentrennung. `TessBaseAPI` ist nicht threadsicher:
 * diese Engine erzeugt pro Erkennung eine eigene Instanz und recycelt sie
 * in `finally`.
 *
 * Datenpfad: app-privates Verzeichnis mit Unterordner `tessdata/`
 * (Modelle werden vom ModelManager dorthin installiert).
 *
 * API gegen 4.9.0 verifiziert (2026-12-28, CI): Paket
 * `com.googlecode.tesseract.android`, `getHOCRText(int)`, `recycle()`.
 * Offen bleibt nur: Sprachnamen für `script/Fraktur` auf dem Gerät testen.
 * Fällt hOCR zur Laufzeit aus, wird nur der UTF8-Volltext geliefert.
 */
class TesseractEngine(
    private val tessDataPath: String,
) : OcrEngine {

    override val id: OcrEngineId = OcrEngineId.TESSERACT

    override val capabilities = EngineCapabilities(
        supportsPageLevel = false,
        supportsLineBoxes = true,
        supportsWordBoxes = true,
        supportsWordConfidence = true,
        streamsTokens = false,
        approxRamBytes = 150_000_000,
    )

    private val bus = ProgressBus()
    override fun progress(): Flow<EngineProgress> = bus.flow

    override suspend fun recognize(image: PageImageRef, options: OcrOptions): OcrResult =
        withContext(Dispatchers.Default) {
            val start = System.nanoTime()
            bus.emit(EngineProgress.Preparing("Tesseract"))
            val bitmap = BitmapFactory.decodeFile(image.filePath)
                ?: throw IllegalArgumentException("Bild nicht lesbar: ${image.filePath}")
            val tess = TessBaseAPI()
            try {
                val language = options.languages.joinToString("+") { it.ifBlank { "deu" } }
                val initialized = try {
                    tess.init(tessDataPath, language)
                } catch (t: Throwable) {
                    bus.emit(EngineProgress.Failed("Tesseract init: ${t.message}", t))
                    throw t
                }
                check(initialized) {
                    "Tesseract init fehlgeschlagen (Sprache '$language', Pfad '$tessDataPath')"
                }
                tess.setImage(bitmap)

                val plainText = tess.getUTF8Text() ?: ""
                val hocr = try {
                    tess.getHOCRText(0)
                } catch (t: Throwable) {
                    null // Fallback: nur UTF8-Text (s. TODO oben)
                }
                val parsed = if (!hocr.isNullOrBlank()) HocrParser.parse(hocr) else emptyList()
                val regions = if (parsed.isNotEmpty()) {
                    listOf(TextRegion(lines = parsed))
                } else if (plainText.isNotBlank()) {
                    listOf(
                        TextRegion(
                            lines = plainText.lines().filter { it.isNotBlank() }
                                .map { TextLine(text = it) },
                        ),
                    )
                } else {
                    emptyList()
                }
                val elapsed = (System.nanoTime() - start) / 1_000_000
                bus.emit(EngineProgress.Done(elapsed))
                OcrResult(
                    engineId = id,
                    regions = regions,
                    durationMs = elapsed,
                    modelName = "Tesseract ($language)",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                tess.recycle()
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
}

/**
 * Minimaler hOCR-Parser (rein Kotlin): extrahiert ocr_line/ocrx_word
 * Spans mit bbox + x_wconf. Großzügig gegen Attribut-Reihenfolgen.
 * Ersetzt nicht die Wort-Iterator-API, reicht aber für EXIF-unabhängige
 * Boxen (Tesseract-hOCR enthält bbox/x_wconf direkt).
 */
object HocrParser {

    private val wordRegex = Regex(
        """<span[^>]*class='ocrx_word'[^>]*>(.*?)</span>|<span[^>]*class="ocrx_word"[^>]*>(.*?)</span>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val lineRegex = Regex(
        """<span[^>]*class='ocr_line'[^>]*>(.*?)</span>\s*(?=</p>|<span[^>]*class='ocr_line')""",
        RegexOption.DOT_MATCHES_ALL,
    )

    fun parse(hocr: String): List<TextLine> {
        // Zeilen über die ocr_line-Spans schneiden; Wörter darin einzeln parsen.
        val lines = mutableListOf<TextLine>()
        val lineStarts = Regex("""<span[^>]*class=['"]ocr_line['"][^>]*>""")
            .findAll(hocr).map { it.range.first }.toList()
        val pageEnd = hocr.indexOf("</div>")
        val boundaries = lineStarts.indices.map { i ->
            val nextStart = lineStarts.getOrNull(i + 1) ?: Int.MAX_VALUE
            val endByPage = if (pageEnd > lineStarts[i]) pageEnd else Int.MAX_VALUE
            minOf(nextStart, endByPage, hocr.length)
        }
        lineStarts.forEachIndexed { i, start ->
            val end = boundaries[i]
            val segment = hocr.substring(start, end)
            val titleMatch = Regex("""title=['"]([^'"]*)['"]""").find(segment)
            val lineBox = titleMatch?.let { parseBbox(it.groupValues[1]) }
            val words = mutableListOf<TextWord>()
            wordRegex.findAll(segment).forEach { m ->
                val inner = m.groupValues[1].ifEmpty { m.groupValues[2] }
                val tag = m.value.substringBefore(">")
                val bbox = Regex("""bbox\s+(-?\d+)\s+(-?\d+)\s+(-?\d+)\s+(-?\d+)""")
                    .find(tag)?.let {
                        BoundingBox(
                            it.groupValues[1].toInt(), it.groupValues[2].toInt(),
                            it.groupValues[3].toInt(), it.groupValues[4].toInt(),
                        )
                    }
                val conf = Regex("""x_wconf\s+(\d+)""").find(tag)
                    ?.groupValues?.get(1)?.toFloatOrNull()?.div(100f)
                val text = Regex("""<[^>]+>""").replace(inner, "").trim()
                    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                    .replace("&quot;", "\"").replace("&apos;", "'")
                if (text.isNotEmpty()) {
                    words.add(TextWord(text = text, boundingBox = bbox, confidence = conf?.coerceIn(0f, 1f)))
                }
            }
            val fallbackText = segment.substringAfter(">", "")
                .let { Regex("""<[^>]+>""").replace(it, "").trim() }
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'")
                .replace(Regex("\\s+"), " ")
            val text = if (words.isNotEmpty()) words.joinToString(" ") { it.text }
            else fallbackText.orEmpty()
            if (text.isNotBlank() || words.isNotEmpty()) {
                lines.add(
                    TextLine(
                        text = text,
                        polygon = lineBox?.toPolygon(),
                        words = words,
                        confidence = words.mapNotNull { it.confidence }
                            .takeIf { it.isNotEmpty() }?.average()?.toFloat(),
                    ),
                )
            }
        }
        return lines
    }

    private fun parseBbox(title: String): BoundingBox? =
        Regex("""bbox\s+(-?\d+)\s+(-?\d+)\s+(-?\d+)\s+(-?\d+)""").find(title)?.let {
            BoundingBox(
                it.groupValues[1].toInt(), it.groupValues[2].toInt(),
                it.groupValues[3].toInt(), it.groupValues[4].toInt(),
            )
        }
}
