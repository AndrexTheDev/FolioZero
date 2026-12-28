package dev.foliozero.export

import dev.foliozero.model.Document
import dev.foliozero.model.Normalizer
import dev.foliozero.model.Page
import dev.foliozero.model.TextLayer
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Minimaler, standardkonformer EPUB-3-Writer in reinem Kotlin.
 *
 * Aufbau (EPUB 3.3): `mimetype` (application/epub+zip) **unkomprimiert als
 * erster Eintrag**, `META-INF/container.xml`, Paketdokument (content.opf)
 * mit Navigation (`nav.xhtml`, spine als "auto"-Navigation), ein Kapitel-
 * XHTML pro Seite. Optional eingebettete OFL-Fontdateien (TTF) werden in
 * `fonts/` aufgenommen und per @font-face referenziert.
 *
 * Bewusst kein epub4j/epublib: siehe docs/RESEARCH_LOG.md §4
 * (Android-kxml2-Relokation bzw. Pre-Release-Status der Kandidaten).
 */
object EpubExporter {

    data class EmbeddedFont(val fileName: String, val bytes: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is EmbeddedFont && fileName == other.fileName && bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = 31 * fileName.hashCode() + bytes.contentHashCode()
    }

    fun export(
        document: Document,
        layer: TextLayer,
        fonts: List<EmbeddedFont> = emptyList(),
        language: String = "de",
    ): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            // 1) mimetype: STORED, erster Eintrag, exakte Länge + CRC32 erforderlich.
            val mime = "application/epub+zip".toByteArray(Charsets.UTF_8)
            val mimeEntry = ZipEntry("mimetype")
            mimeEntry.method = ZipEntry.STORED
            mimeEntry.size = mime.size.toLong()
            mimeEntry.compressedSize = mime.size.toLong()
            val crc = CRC32()
            crc.update(mime)
            mimeEntry.crc = crc.value
            zip.putNextEntry(mimeEntry)
            zip.write(mime)
            zip.closeEntry()

            // 2) Container
            putText(zip, "META-INF/container.xml", CONTAINER_XML)

            // 3) Fonts (optional)
            fonts.forEach { font ->
                zip.putNextEntry(ZipEntry("OEBPS/fonts/${sanitize(font.fileName)}"))
                zip.write(font.bytes)
                zip.closeEntry()
            }

            // 4) Kapitel je Seite
            document.pages.forEachIndexed { index, page ->
                putText(zip, "OEBPS/chapter_${index + 1}.xhtml", chapterXhtml(document, page, index, layer, fonts))
            }

            // 5) Navigation + Paketdokument
            putText(zip, "OEBPS/nav.xhtml", navXhtml(document))
            putText(zip, "OEBPS/content.opf", contentOpf(document, fonts, language))
        }
        return buffer.toByteArray()
    }

    private fun putText(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "font.ttf" }

    private fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> if (c.code < 0x20 && c != '\t' && c != '\n' && c != '\r') {
                append('?')
            } else append(c)
        }
    }

    private fun chapterXhtml(
        document: Document,
        page: Page,
        index: Int,
        layer: TextLayer,
        fonts: List<EmbeddedFont>,
    ): String {
        val text = page.textOf(layer)
        val paragraphs = text.lines().joinToString("\n") { line ->
            val t = if (layer == TextLayer.NORMALIZED) Normalizer.normalize(line) else line
            "    <p>${esc(t)}</p>"
        }
        val fontCss = if (fonts.isEmpty()) "" else fonts.joinToString("\n") { font ->
            val fam = sanitize(font.fileName).substringBeforeLast('.')
            "    @font-face { font-family: '$fam'; src: url('fonts/${sanitize(font.fileName)}'); }\n" +
                "    body { font-family: '$fam', serif; }"
        }
        return """
        <?xml version="1.0" encoding="utf-8"?>
        <!DOCTYPE html>
        <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="de" xml:lang="de">
        <head>
          <title>${esc(document.title)} — Seite ${index + 1}</title>
          <style>
        $fontCss
            body { line-height: 1.5; }
          </style>
        </head>
        <body>
          <section epub:type="chapter">
            <h1>${esc(document.title)}</h1>
        $paragraphs
          </section>
        </body>
        </html>
        """.trimIndent() + "\n"
    }

    private fun navXhtml(document: Document): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<!DOCTYPE html>\n")
        append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" lang=\"de\" xml:lang=\"de\">\n")
        append("  <head><title>Inhalt</title></head>\n")
        append("  <body>\n    <nav epub:type=\"toc\">\n      <h1>Inhalt</h1>\n      <ol>\n")
        document.pages.forEachIndexed { i, _ ->
            append("        <li><a href=\"chapter_").append(i + 1).append(".xhtml\">Seite ")
                .append(i + 1).append("</a></li>\n")
        }
        append("      </ol>\n    </nav>\n  </body>\n</html>\n")
    }

    private fun contentOpf(document: Document, fonts: List<EmbeddedFont>, language: String): String {
        val identifier = "urn:foliozero:" + UUID.nameUUIDFromBytes(document.id.toByteArray(Charsets.UTF_8)).toString()
        val modifiedClean = Instant.now().toString().replace(Regex("\\.\\d+Z$"), "Z")
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" ").append("unique-identifier=\"bookid\">\n")
            append("  <metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n")
            append("    <dc:identifier id=\"bookid\">${esc(identifier)}</dc:identifier>\n")
            append("    <dc:title>").append(esc(document.title)).append("</dc:title>\n")
            append("    <dc:language>").append(esc(language)).append("</dc:language>\n")
            append("    <dc:creator>FolioZero</dc:creator>\n")
            append("    <meta property=\"dcterms:modified\">").append(modifiedClean).append("</meta>\n")
            append("  </metadata>\n")
            append("  <manifest>\n")
            append("    <item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n")
            document.pages.forEachIndexed { i, _ ->
                append("    <item id=\"chap").append(i + 1).append("\" href=\"chapter_").append(i + 1)
                    .append(".xhtml\" media-type=\"application/xhtml+xml\"/>\n")
            }
            fonts.forEachIndexed { i, font ->
                append("    <item id=\"font").append(i + 1).append("\" href=\"fonts/")
                    .append(esc(sanitize(font.fileName)))
                    .append("\" media-type=\"application/font-sfnt\"/>\n")
            }
            append("  </manifest>\n")
            append("  <spine>\n")
            document.pages.forEachIndexed { i, _ ->
                append("    <itemref idref=\"chap").append(i + 1).append("\"/>\n")
            }
            append("  </spine>\n")
            append("</package>\n")
        }
    }

    private const val CONTAINER_XML: String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">\n" +
            "  <rootfiles>\n" +
            "    <rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>\n" +
            "  </rootfiles>\n" +
            "</container>\n"
}
