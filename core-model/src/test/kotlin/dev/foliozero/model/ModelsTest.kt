package dev.foliozero.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ModelsTest {

    @Test
    fun boundingBoxFromPolygon() {
        val box = BoundingBox.ofPolygon(listOf(Point(10, 30), Point(2, 5), Point(40, 9)))
        assertEquals(BoundingBox(2, 5, 40, 30), box)
        assertEquals(38, box.width)
        assertEquals(25, box.height)
    }

    @Test
    fun emptyPolygonRejected() {
        try {
            BoundingBox.ofPolygon(emptyList())
            fail("leeres Polygon muss IllegalArgumentException auslösen")
        } catch (expected: IllegalArgumentException) {
            // erwartet
        }
    }

    @Test
    fun wordConfidenceRangeChecked() {
        try {
            TextWord(text = "x", confidence = 1.5f)
            fail("confidence > 1 muss abgelehnt werden")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("0..1"))
        }
    }

    @Test
    fun normalizerMapsLongSAndLigaturesButKeepsSharpS() {
        assertEquals(
            "sund rffl ß",
            Normalizer.normalize("ſund ꝛﬀl ß"),
        )
    }

    @Test
    fun pageFallsBackToEngineTextAndNormalizes() {
        val page = Page(
            regions = listOf(
                TextRegion(
                    lines = listOf(
                        TextLine(text = "Im ſiefigen Amte"),
                        TextLine(text = "ſtehet geſchrieben"),
                    ),
                ),
            ),
        )
        assertEquals("Im ſiefigen Amte\nſtehet geſchrieben", page.textOf(TextLayer.DIPLOMATIC))
        assertEquals("Im siefigen Amte\nstehet geschrieben", page.textOf(TextLayer.NORMALIZED))
    }

    @Test
    fun correctionWinsOverEngineText() {
        val page = Page(
            regions = listOf(TextRegion(lines = listOf(TextLine(text = "alt")))),
            corrections = mapOf(TextLayer.DIPLOMATIC to listOf("neu korrigiert")),
        )
        assertEquals("neu korrigiert", page.textOf(TextLayer.DIPLOMATIC))
    }

    @Test
    fun ccBySaManifestNeedsAttributionDialog() {
        val m = ModelManifest(
            id = "kurrent-1b",
            displayName = "Kurrent Transcriber 1B (GGUF)",
            license = "CC-BY-SA-4.0",
            downloadUrl = "https://huggingface.co/13fragments/kurrent-transcriber-1b-GGUF/resolve/main/text-q8_0.gguf",
            sizeBytes = 639_445_056,
            purposeKey = "model_kurrent_purpose",
            files = listOf("text-q8_0.gguf", "mmproj-bf16.gguf"),
            externalDownloadOnly = true,
        )
        assertTrue(m.licenseNeedsAttributionDialog)
        assertTrue(m.externalDownloadOnly)
    }
}
