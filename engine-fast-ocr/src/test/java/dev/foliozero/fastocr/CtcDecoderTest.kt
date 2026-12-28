package dev.foliozero.fastocr

import dev.foliozero.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CtcDecoderTest {

    // Index: 0=blank, 1='a', 2='b', 3='ſ'
    private val dict = listOf("blank", "a", "b", "ſ")

    private fun step(best: Int): FloatArray {
        val arr = FloatArray(4)
        arr[best] = 0.9f
        arr[(best + 1) % 4] = 0.1f
        return arr
    }

    @Test
    fun collapsesRepeatsAndRemovesBlanks() {
        // a a blank a b b ſ  -> "aabſ" (aa collapses, blank enables new a)
        val probs = listOf(step(1), step(1), step(0), step(1), step(2), step(2), step(3))
        val decoded = CtcDecoder.decode(probs, dict)
        assertEquals("aabſ", decoded.text)
        assertTrue(decoded.confidence in 0.89f..0.91f)
    }

    @Test
    fun allBlankGivesEmptyTextZeroConfidence() {
        val decoded = CtcDecoder.decode(listOf(step(0), step(0)), dict)
        assertEquals("", decoded.text)
        assertEquals(0f, decoded.confidence)
    }

    @Test
    fun logitsPathAppliesSoftmax() {
        val logits = listOf(
            floatArrayOf(-10f, 5f, -10f, -10f),
            floatArrayOf(-10f, -10f, 5f, -10f),
        )
        val decoded = CtcDecoder.decodeLogits(logits, dict)
        assertEquals("ab", decoded.text)
        assertTrue(decoded.confidence > 0.99f)
    }

    @Test
    fun softmaxSumsToOne() {
        val out = CtcDecoder.softmax(floatArrayOf(1f, 2f, 3f))
        assertEquals(1.0, out.sum().toDouble(), 1e-5)
    }

    @Test
    fun parsesCharacterDictFromYml() {
        val yml = """
            PostProcess:
              name: CTCLabelDecode
            character_dict:
            - 'blank'
            - 'a'
            - 'ſ'
            - 'b'
            other_key: 1
        """.trimIndent()
        assertEquals(listOf("blank", "a", "ſ", "b"), CtcDecoder.parseCharacterDict(yml))
    }

    @Test
    fun dictParserAddsBlankWhenMissing() {
        val yml = "character_dict:\n- 'x'\n- 'y'\n"
        assertEquals(listOf("blank", "x", "y"), CtcDecoder.parseCharacterDict(yml))
    }

    @Test
    fun readingOrderGroupsLinesTopToBottomLeftToRight() {
        val secondLineRight = BoundingBox(300, 105, 500, 135)
        val firstLineRight = BoundingBox(300, 10, 500, 40)
        val secondLineLeft = BoundingBox(10, 100, 200, 130)
        val firstLineLeft = BoundingBox(10, 12, 200, 42)
        val sorted = ReadingOrder.sort(listOf(secondLineRight, firstLineRight, secondLineLeft, firstLineLeft))
        assertEquals(listOf(firstLineLeft, firstLineRight, secondLineLeft, secondLineRight), sorted)
    }

    @Test
    fun detectionBoxesFindsComponents() {
        val w = 20; val h = 10
        val probs = FloatArray(w * h)
        // Rechteck 1: x 2..6, y 2..4 ; Rechteck 2: x 12..17, y 7..8
        for (y in 2..4) for (x in 2..6) probs[y * w + x] = 0.9f
        for (y in 7..8) for (x in 12..17) probs[y * w + x] = 0.8f
        probs[0 * w + 0] = 0.9f // einzelner Pixel, unter minArea
        val boxes = DetectionBoxes.boxesFromProbabilityMap(probs, w, h, threshold = 0.3f, minAreaPx = 5)
        assertEquals(2, boxes.size)
        assertEquals(BoundingBox(2, 2, 6, 4), boxes[0])
        assertEquals(BoundingBox(12, 7, 17, 8), boxes[1])
    }

    @Test
    fun hocrParserExtractsLinesWordsAndConfidence() {
        val hocr = """
            <div class='ocr_page' title='bbox 0 0 800 600'>
            <span class='ocr_line' title='bbox 10 20 300 50; baseline 10 45 300 45'>
            <span class='ocrx_word' title='bbox 10 20 100 50; x_wconf 92'>Im</span>
            <span class='ocrx_word' title='bbox 110 20 290 50; x_wconf 87'>ſiefigen</span>
            </span>
            <span class='ocr_line' title='bbox 10 70 200 95'>
            <span class='ocrx_word' title='bbox 10 70 190 95; x_wconf 99'>Amte</span>
            </span>
            </div>
        """.trimIndent()
        val lines = HocrParser.parse(hocr)
        assertEquals(2, lines.size)
        assertEquals("Im ſiefigen", lines[0].text)
        assertEquals(2, lines[0].words.size)
        assertEquals(0.92f, lines[0].words[0].confidence)
        assertEquals(BoundingBox(110, 20, 290, 50), lines[0].words[1].boundingBox)
        assertEquals("Amte", lines[1].text)
    }
}
