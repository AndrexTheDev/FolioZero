package dev.foliozero.export

import dev.foliozero.model.Document
import dev.foliozero.model.Normalizer
import dev.foliozero.model.Page
import dev.foliozero.model.TextLayer
import dev.foliozero.model.TextLine
import dev.foliozero.model.TextRegion
import java.time.Instant

/**
 * Reine Kotlin-Exporter (kein Android, keine Fremd-XML-Library).
 *
 * PAGE folgt dem 2019er-Schema-Namespace, ALTO dem v4-Namespace.
 * Die Zeichenerzeugung erfolgt per StringBuilder + explizitem Escaping;
 * Tests prüfen Well-Checkedheit mit dem JDK-XML-Parser. Strikte
 * XSD-Validierung gegen die offiziellen Schemata ist ein CI-Schritt
 * (Schemata werden nicht ins Repo kopiert, Lizenz/Abruf: siehe
 * docs/DEVICE_TEST_CHECKLIST.md).
 */
object Exporters {

    private fun xmlEscape(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> if (c.code < 0x20 && c != '\t' && c != '\n' && c != '\r') {
                append('?') // in XML 1.0 verbotene Steuerzeichen neutralisieren
            } else append(c)
        }
    }

    private fun htmlEscape(s: String): String = xmlEscape(s)

    private fun pointsAttr(points: List<dev.foliozero.model.Point>): String =
        points.joinToString(" ") { "${it.x},${it.y}" }

    // ---------------------------------------------------------------- TXT / MD

    fun toText(document: Document, layer: TextLayer): String =
        document.pages.joinToString("\n\n") { page ->
            page.textOf(layer)
        }.trimEnd() + "\n"

    fun toMarkdown(document: Document, layer: TextLayer): String = buildString {
        append("# ").append(document.title).append("\n\n")
        document.pages.forEachIndexed { index, page ->
            append("<!-- page ").append(index + 1).append(" -->\n\n")
            val text = page.textOf(layer)
            // Absätze: Zeilen eines Absatzes bleiben umbrochen stehen (Markdown-Hardbreak).
            append(text.lines().joinToString("  \n"))
            append("\n\n")
        }
    }

    // ---------------------------------------------------------------- PAGE XML (2019)

    fun toPageXml(document: Document, pageIndex: Int, layer: TextLayer): String {
        require(pageIndex in document.pages.indices) { "pageIndex ausserhalb: $pageIndex" }
        val page = document.pages[pageIndex]
        val now = Instant.now().toString()
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<PcGts xmlns=\"http://schema.primaresearch.org/PAGE/gts/page2019\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" ")
            append("xsi:schemaLocation=\"http://schema.primaresearch.org/PAGE/gts/page2019 http://schema.primaresearch.org/PAGE/gts/page2019.xsd\">\n")
            append("  <Metadata>\n")
            append("    <Creator>FolioZero</Creator>\n")
            append("    <Created>").append(now).append("</Created>\n")
            append("    <LastChange>").append(now).append("</LastChange>\n")
            append("  </Metadata>\n")
            append("  <Page imageFilename=\"").append(xmlEscape(page.imagePath ?: "page${pageIndex + 1}.jpg"))
                .append("\" imageWidth=\"").append(page.imageWidth).append("\" imageHeight=\"").append(page.imageHeight).append("\">\n")
            page.regions.forEachIndexed { ri, region -> appendRegionPage(region, ri, layer) }
            append("  </Page>\n")
            append("</PcGts>\n")
        }
    }

    private fun StringBuilder.appendRegionPage(region: TextRegion, ri: Int, layer: TextLayer) {
        append("    <TextRegion id=\"r${region.id.hashCode().toUInt()}_$ri\" type=\"paragraph\">\n")
        region.polygon?.let { append("      <Coords points=\"").append(pointsAttr(it)).append("\"/>\n") }
        region.lines.forEach { line -> appendLinePage(line, layer) }
        append("    </TextRegion>\n")
    }

    private fun StringBuilder.appendLinePage(line: TextLine, layer: TextLayer) {
        val text = if (layer == TextLayer.NORMALIZED) Normalizer.normalize(line.text) else line.text
        append("      <TextLine id=\"l${line.id.hashCode().toUInt()}\">\n")
        line.polygon?.let { append("        <Coords points=\"").append(pointsAttr(it)).append("\"/>\n") }
        line.baseline?.let { append("        <Baseline points=\"").append(pointsAttr(it)).append("\"/>\n") }
        append("        <Unicode>").append(xmlEscape(text)).append("</Unicode>\n")
        line.words.forEach { word ->
            val w = if (layer == TextLayer.NORMALIZED) Normalizer.normalize(word.text) else word.text
            append("        <Word id=\"w${word.id.hashCode().toUInt()}\"")
            word.confidence?.let { append(" conf=\"").append(it.toString()).append("\"") }
            append(">\n")
            word.boundingBox?.let { append("          <Coords points=\"").append(pointsAttr(it.toPolygon())).append("\"/>\n") }
            append("          <Unicode>").append(xmlEscape(w)).append("</Unicode>\n")
            append("        </Word>\n")
        }
        append("      </TextLine>\n")
    }

    // ---------------------------------------------------------------- ALTO (v4)

    fun toAltoXml(document: Document, pageIndex: Int, layer: TextLayer): String {
        require(pageIndex in document.pages.indices) { "pageIndex ausserhalb: $pageIndex" }
        val page = document.pages[pageIndex]
        val w = page.imageWidth.coerceAtLeast(0)
        val h = page.imageHeight.coerceAtLeast(0)
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<alto xmlns=\"http://www.loc.gov/standards/alto/ns-v4#\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" ")
            append("xsi:schemaLocation=\"http://www.loc.gov/standards/alto/ns-v4# http://www.loc.gov/standards/alto/v4/alto-4-2.xsd\">\n")
            append("  <Layout>\n")
            append("    <Page ID=\"p").append(pageIndex + 1).append("\" WIDTH=\"").append(w)
                .append("\" HEIGHT=\"").append(h).append("\">\n")
            append("      <PrintSpace WIDTH=\"").append(w).append("\" HEIGHT=\"").append(h).append("\">\n")
            page.regions.forEachIndexed { ri, region ->
                val rb = region.boundingBox
                append("        <TextBlock ID=\"b${region.id.hashCode().toUInt()}_$ri\"")
                if (rb != null) {
                    append(" HPOS=\"").append(rb.left).append("\" VPOS=\"").append(rb.top)
                        .append("\" WIDTH=\"").append(rb.width).append("\" HEIGHT=\"").append(rb.height).append("\"")
                }
                append(">\n")
                append("          <Paragraph>\n")
                region.lines.forEach { line -> appendLineAlto(line, layer) }
                append("          </Paragraph>\n")
                append("        </TextBlock>\n")
            }
            append("      </PrintSpace>\n")
            append("    </Page>\n")
            append("  </Layout>\n")
            append("</alto>\n")
        }
    }

    private fun StringBuilder.appendLineAlto(line: TextLine, layer: TextLayer) {
        val lb = line.boundingBox ?: line.words.firstOrNull()?.boundingBox
        append("            <Line ID=\"l${line.id.hashCode().toUInt()}\"")
        if (lb != null) {
            append(" HPOS=\"").append(lb.left).append("\" VPOS=\"").append(lb.top)
                .append("\" WIDTH=\"").append(lb.width).append("\" HEIGHT=\"").append(lb.height).append("\"")
        }
        append(">\n")
        if (line.words.isNotEmpty()) {
            line.words.forEach { word ->
                val w = if (layer == TextLayer.NORMALIZED) Normalizer.normalize(word.text) else word.text
                append("              <String ID=\"w${word.id.hashCode().toUInt()}\" CONTENT=\"").append(xmlEscape(w)).append("\"")
                word.boundingBox?.let {
                    append(" HPOS=\"").append(it.left).append("\" VPOS=\"").append(it.top)
                        .append("\" WIDTH=\"").append(it.width).append("\" HEIGHT=\"").append(it.height).append("\"")
                }
                word.confidence?.let { append(" WC=\"").append(it.toString()).append("\"") }
                append("/>\n")
            }
        } else {
            val t = if (layer == TextLayer.NORMALIZED) Normalizer.normalize(line.text) else line.text
            append("              <String ID=\"w${line.id.hashCode().toUInt()}\" CONTENT=\"").append(xmlEscape(t)).append("\"")
            lb?.let {
                append(" HPOS=\"").append(it.left).append("\" VPOS=\"").append(it.top)
                    .append("\" WIDTH=\"").append(it.width).append("\" HEIGHT=\"").append(it.height).append("\"")
            }
            append("/>\n")
        }
        append("            </Line>\n")
    }

    // ---------------------------------------------------------------- hOCR (HTML5)

    fun toHocR(document: Document, pageIndex: Int, layer: TextLayer): String {
        require(pageIndex in document.pages.indices) { "pageIndex ausserhalb: $pageIndex" }
        val page = document.pages[pageIndex]
        return buildString {
            append("<!DOCTYPE html>\n<html lang=\"de\">\n<head>\n<meta charset=\"utf-8\">\n")
            append("<title>").append(htmlEscape(document.title)).append(" — Seite ").append(pageIndex + 1).append("</title>\n")
            append("</head>\n<body>\n")
            append("<div class=\"ocr_page\" title=\"image '").append(htmlEscape(page.imagePath ?: ""))
                .append("'; bbox 0 0 ").append(page.imageWidth).append(' ').append(page.imageHeight)
                .append("; ppageno ").append(pageIndex + 1).append("\">\n")
            page.regions.forEach { region ->
                append("<p class=\"ocr_par\">")
                region.lines.forEach { line ->
                    append("<span class=\"ocr_line\" title=\"")
                    line.boundingBox?.let { append("bbox ${it.left} ${it.top} ${it.right} ${it.bottom}; ") }
                    line.baseline?.takeIf { it.size >= 2 }?.let {
                        append("baseline ${it.first().x} ${it.first().y} ${it.last().x} ${it.last().y}; ")
                    }
                    append("\">")
                    if (line.words.isNotEmpty()) {
                        line.words.forEach { word ->
                            val w = if (layer == TextLayer.NORMALIZED) Normalizer.normalize(word.text) else word.text
                            append("<span class=\"ocrx_word\" title=\"")
                            word.boundingBox?.let { append("bbox ${it.left} ${it.top} ${it.right} ${it.bottom}; ") }
                            word.confidence?.let { append("x_wconf ").append((it * 100).toInt()).append("; ") }
                            append("\">").append(htmlEscape(w)).append("</span> ")
                        }
                    } else {
                        val t = if (layer == TextLayer.NORMALIZED) Normalizer.normalize(line.text) else line.text
                        append(htmlEscape(t))
                    }
                    append("</span> ")
                }
                append("</p>\n")
            }
            append("</div>\n</body>\n</html>\n")
        }
    }

    // ---------------------------------------------------------------- TEI (minimales Faksimile-Gerüst)

    fun toTeiXml(document: Document, layer: TextLayer): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<TEI xmlns=\"http://www.tei-c.org/ns/1.0\">\n")
        append("  <teiHeader>\n    <fileDesc>\n      <titleStmt><title>").append(xmlEscape(document.title))
            .append("</title></titleStmt>\n")
        append("      <publicationStmt><p>Erstellt mit FolioZero (offline OCR/HTR).</p></publicationStmt>\n")
        append("      <sourceDesc><p>Transkription aus einem Digitalisat; Faksimile siehe facsimile-Element.</p></sourceDesc>\n")
        append("    </fileDesc>\n  </teiHeader>\n")
        append("  <facsimile>\n")
        document.pages.forEachIndexed { pi, page ->
            append("    <surface xml:id=\"p").append(pi + 1)
                .append("\" ulx=\"0\" uly=\"0\" lrx=\"").append(page.imageWidth)
                .append("\" lry=\"").append(page.imageHeight).append("\">\n")
            page.imagePath?.let { append("      <graphic url=\"").append(xmlEscape(it)).append("\"/>\n") }
            page.regions.forEach { region ->
                region.boundingBox?.let { rb ->
                    append("      <zone xml:id=\"z${region.id.hashCode().toUInt()}\"")
                        .append(" ulx=\"").append(rb.left).append("\" uly=\"").append(rb.top)
                        .append("\" lrx=\"").append(rb.right).append("\" lry=\"").append(rb.bottom).append("\"/>\n")
                }
                region.lines.forEach { line ->
                    line.boundingBox?.let { lb ->
                        append("      <zone xml:id=\"zl${line.id.hashCode().toUInt()}\"")
                            .append(" ulx=\"").append(lb.left).append("\" uly=\"").append(lb.top)
                            .append("\" lrx=\"").append(lb.right).append("\" lry=\"").append(lb.bottom).append("\"/>\n")
                    }
                }
            }
            append("    </surface>\n")
        }
        append("  </facsimile>\n")
        append("  <text>\n    <body>\n")
        document.pages.forEach { page ->
            append("      <p>")
            page.regions.forEach { region ->
                region.lines.forEach { line ->
                    val t = if (layer == TextLayer.NORMALIZED) Normalizer.normalize(line.text) else line.text
                    append("<line facs=\"#zl").append(line.id.hashCode().toUInt()).append("\">")
                        .append(xmlEscape(t)).append("</line>\n")
                }
            }
            append("</p>\n")
        }
        append("    </body>\n  </text>\n")
        append("</TEI>\n")
    }

    /** Dateiname-Vorschläge für Exporte (ohne Pfadbestandteile aus dem Titel). */
    fun suggestedFileName(document: Document, suffix: String): String {
        val base = document.title.trim().replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").trim('_')
        return (base.ifEmpty { "foliozero-dokument" }) + suffix
    }
}
