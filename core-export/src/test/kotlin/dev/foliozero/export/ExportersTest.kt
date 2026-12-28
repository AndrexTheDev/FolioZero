package dev.foliozero.export

import dev.foliozero.model.BoundingBox
import dev.foliozero.model.Document
import dev.foliozero.model.Page
import dev.foliozero.model.Point
import dev.foliozero.model.TextLine
import dev.foliozero.model.TextLayer
import dev.foliozero.model.TextRegion
import dev.foliozero.model.TextWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document as XmlDocument
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class ExportersTest {

    private fun fixture(): Document {
        val line1 = TextLine(
            text = "Im ſiefigen Amte & Co. <verzeichnet>",
            polygon = listOf(Point(10, 20), Point(500, 20), Point(500, 60), Point(10, 60)),
            baseline = listOf(Point(10, 55), Point(500, 55)),
            words = listOf(
                TextWord(text = "Im", boundingBox = BoundingBox(10, 20, 60, 60), confidence = 0.99f),
                TextWord(text = "ſiefigen", boundingBox = BoundingBox(70, 20, 200, 60), confidence = 0.87f),
                TextWord(text = "Amte", boundingBox = BoundingBox(210, 20, 290, 60)),
                TextWord(text = "&", boundingBox = BoundingBox(300, 20, 330, 60)),
                TextWord(text = "Co.", boundingBox = BoundingBox(340, 20, 390, 60)),
                TextWord(text = "<verzeichnet>", boundingBox = BoundingBox(400, 20, 500, 60)),
            ),
            confidence = 0.93f,
        )
        val line2 = TextLine(text = "daß Steuer entrichtet.")
        val page = Page(
            imagePath = "scan1.jpg",
            imageWidth = 2480,
            imageHeight = 3508,
            regions = listOf(
                TextRegion(
                    polygon = listOf(Point(10, 20), Point(600, 20), Point(600, 200), Point(10, 200)),
                    lines = listOf(line1, line2),
                ),
            ),
            engineId = "PP_OCR_V5_ONNX",
        )
        return Document(title = "Amtsbuch & <Test>", pages = listOf(page))
    }

    private fun parseXml(xml: String): XmlDocument {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun textDiplomaticKeepsLongS() {
        val txt = Exporters.toText(fixture(), TextLayer.DIPLOMATIC)
        assertTrue(txt.contains("ſiefigen"))
        assertTrue(txt.endsWith("\n"))
    }

    @Test
    fun textNormalizedMapsLongS() {
        val txt = Exporters.toText(fixture(), TextLayer.NORMALIZED)
        assertTrue(txt.contains("siefigen"))
        assertFalse(txt.contains("ſ"))
    }

    @Test
    fun markdownHasTitleAndPageComment() {
        val md = Exporters.toMarkdown(fixture(), TextLayer.DIPLOMATIC)
        assertTrue(md.startsWith("# Amtsbuch & <Test>"))
        assertTrue(md.contains("<!-- page 1 -->"))
    }

    @Test
    fun pageXmlWellFormedAndHasNamespaceAndWords() {
        val xml = Exporters.toPageXml(fixture(), 0, TextLayer.DIPLOMATIC)
        val doc = parseXml(xml)
        assertEquals("PcGts", doc.documentElement.localName)
        assertEquals(
            "http://schema.primaresearch.org/PAGE/gts/page2019",
            doc.documentElement.namespaceURI,
        )
        assertTrue(xml.contains("points=\"10,20 500,20 500,60 10,60\""))
        assertTrue(xml.contains("&amp;"))
        assertTrue(xml.contains("<Word"))
        assertTrue(xml.contains("conf=\"0.99\""))
    }

    @Test
    fun altoXmlWellFormedWithStringContentAndWc() {
        val xml = Exporters.toAltoXml(fixture(), 0, TextLayer.DIPLOMATIC)
        val doc = parseXml(xml)
        assertEquals("alto", doc.documentElement.localName)
        assertEquals("http://www.loc.gov/standards/alto/ns-v4#", doc.documentElement.namespaceURI)
        assertTrue(xml.contains("CONTENT=\"ſiefigen\""))
        assertTrue(xml.contains("WC=\"0.87\""))
        assertTrue(xml.contains("WIDTH=\"2480\""))
    }

    @Test
    fun hocRContainsClassesAndWordConfidence() {
        val h = Exporters.toHocR(fixture(), 0, TextLayer.NORMALIZED)
        assertTrue(h.contains("class=\"ocr_page\""))
        assertTrue(h.contains("class=\"ocr_line\""))
        assertTrue(h.contains("class=\"ocrx_word\""))
        assertTrue(h.contains("x_wconf"))
        assertTrue(h.contains("siefigen"))
        assertTrue(h.contains("&lt;verzeichnet&gt;"))
    }

    @Test
    fun teiXmlWellFormedWithFacsimileZones() {
        val xml = Exporters.toTeiXml(fixture(), TextLayer.DIPLOMATIC)
        val doc = parseXml(xml)
        assertEquals("TEI", doc.documentElement.localName)
        assertTrue(xml.contains("<facsimile>"))
        assertTrue(xml.contains("<surface"))
        assertTrue(xml.contains("facs=\"#zl"))
        assertTrue(xml.contains("ſiefigen"))
    }

    @Test
    fun invalidPageIndexRejected() {
        var threw = false
        try {
            Exporters.toPageXml(fixture(), 5, TextLayer.DIPLOMATIC)
        } catch (expected: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun suggestedFileNameSanitizesTitle() {
        val name = Exporters.suggestedFileName(fixture(), ".txt")
        assertEquals("Amtsbuch_Test.txt", name)
    }

    @Test
    fun epubStructureMimetypeFirstAndStored() {
        val bytes = EpubExporter.export(fixture(), TextLayer.DIPLOMATIC)
        val entries = mutableListOf<Pair<String, Int>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val data = zip.readBytes()
                entries.add(entry.name to entry.method)
                if (entry.name == "mimetype") {
                    assertEquals("application/epub+zip", String(data, Charsets.UTF_8))
                    assertEquals(java.util.zip.ZipEntry.STORED, entry.method)
                }
                if (entry.name == "OEBPS/content.opf") {
                    val opf = String(data, Charsets.UTF_8)
                    parseXml(opf) // muss well-formed sein
                    assertTrue(opf.contains("properties=\"nav\""))
                    assertTrue(opf.contains("dcterms:modified"))
                }
                if (entry.name == "OEBPS/nav.xhtml") parseXml(String(data, Charsets.UTF_8))
                if (entry.name == "OEBPS/chapter_1.xhtml") {
                    val x = String(data, Charsets.UTF_8)
                    assertTrue(x.contains("ſiefigen"))
                    assertTrue(x.contains("&amp;"))
                }
                entry = zip.nextEntry
            }
        }
        assertEquals("mimetype", entries.first().first)
        assertTrue(entries.any { it.first == "META-INF/container.xml" })
        assertTrue(entries.any { it.first == "OEBPS/content.opf" })
    }

    @Test
    fun epubWithEmbeddedFontListsFontInOpf() {
        val font = EpubExporter.EmbeddedFont("EBGaramond.ttf", byteArrayOf(0, 1, 0, 0, 9, 9))
        val bytes = EpubExporter.export(fixture(), TextLayer.DIPLOMATIC, fonts = listOf(font))
        val names = mutableListOf<String>()
        var opfText = ""
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                names.add(entry.name)
                if (entry.name == "OEBPS/content.opf") opfText = String(zip.readBytes(), Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        assertTrue(names.contains("OEBPS/fonts/EBGaramond.ttf"))
        assertTrue(opfText.contains("application/font-sfnt"))
    }

    @Test
    fun searchablePdfHeaderXrefAndTextLayer() {
        val bytes = SearchablePdfExporter.export(fixture(), TextLayer.DIPLOMATIC)
        val asString = String(bytes, Charsets.ISO_8859_1)
        assertTrue(asString.startsWith("%PDF-1.4"))
        assertTrue(asString.contains("trailer"))
        assertTrue(asString.contains("/Root 1 0 R"))
        assertTrue(asString.contains("beginbfchar"))
        // ſ (U+017F) muss in der ToUnicode-CMap als <017F> stehen:
        assertTrue(asString.contains("<017F>"))
        // xref-Offset auf "xref" muss stimmen:
        val xrefPos = asString.lastIndexOf("startxref").let {
            asString.substring(it).lineSequence().drop(1).first().trim().toInt()
        }
        assertEquals("xref", asString.substring(xrefPos, xrefPos + 4))
        // Unsichtbarer Text-Modus 3:
        assertTrue(asString.contains(" 3 Tr"))
    }

    @Test
    fun searchablePdfWithJpegEmbedsImageXObject() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
        val images = listOf(SearchablePdfExporter.JpegPage(jpeg, 2480, 3508))
        val bytes = SearchablePdfExporter.export(fixture(), TextLayer.DIPLOMATIC, images = images)
        val asString = String(bytes, Charsets.ISO_8859_1)
        assertTrue(asString.contains("/Subtype /Image"))
        assertTrue(asString.contains("/Im0 Do"))
    }
}
