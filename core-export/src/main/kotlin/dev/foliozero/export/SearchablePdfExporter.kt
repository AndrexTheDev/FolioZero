package dev.foliozero.export

import dev.foliozero.model.Document
import dev.foliozero.model.Normalizer
import dev.foliozero.model.TextLayer
import java.io.ByteArrayOutputStream

/**
 * Minimaler, eigenständiger Writer für durchsuchbare PDFs (PDF 1.4):
 * Bildseite (JPEG wird unverändert per DCTDecode eingebettet) +
 * unsichtbare Textebene (Text-Rendering-Modus 3).
 *
 * Zeichensatz-Trick: Der Text ist unsichtbar, gelesen wird er über die
 * ToUnicode-CMap. Wir vergeben jedem Dokument-Zeichen einen 8-Bit-Code
 * (ab 32) mit eigenem Encoding + ToUnicode. So bleiben auch ſ (U+017F)
 * und ꝛ im Textkanal erhalten, obwohl das Standard-14-Font sie nicht
 * zeichnen könnte. Grenze: 224 unterschiedliche Zeichen; danach greift
 * ein dokumentierter Fallback (Normalisierung + '?' für Rest).
 * Strikte PDF-Validierung (veraPDF o. ä.) ist ein Geräte-/CI-Schritt.
 */
object SearchablePdfExporter {

    /** JPEG-Seite (DCTDecode-Passthrough). PNG muss die App-Schicht umcodieren. */
    data class JpegPage(val jpegBytes: ByteArray, val widthPx: Int, val heightPx: Int) {
        override fun equals(other: Any?): Boolean = other is JpegPage &&
            widthPx == other.widthPx && heightPx == other.heightPx && jpegBytes.contentEquals(other.jpegBytes)

        override fun hashCode(): Int = 31 * (31 * widthPx + heightPx) + jpegBytes.contentHashCode()
    }

    private const val FIRST_CODE = 32
    private const val MAX_DISTINCT = 255 - FIRST_CODE + 1 // 224

    fun export(
        document: Document,
        layer: TextLayer,
        images: List<JpegPage?> = emptyList(),
        useFallbackCharsetWhenFull: Boolean = true,
    ): ByteArray {
        // ---- Zeichenvorrat sammeln (stabile Reihenfolge = Erstsichtung)
        val normalizedTexts: List<List<String>> = document.pages.map { page ->
            page.regions.flatMap { it.lines }.map { line ->
                if (layer == TextLayer.NORMALIZED) Normalizer.normalize(line.text) else line.text
            }
        }
        val wordsPerPage: List<List<Pair<String, dev.foliozero.model.BoundingBox>>> =
            document.pages.mapIndexed { pi, page ->
                val normalizedLayer = layer == TextLayer.NORMALIZED
                page.regions.flatMap { it.lines }.flatMap { line ->
                    if (line.words.isNotEmpty()) {
                        line.words.mapNotNull { w ->
                            w.boundingBox?.let { box ->
                                (if (normalizedLayer) Normalizer.normalize(w.text) else w.text) to box
                            }
                        }
                    } else {
                        line.boundingBox?.let { box ->
                            val t = (if (normalizedLayer) Normalizer.normalize(line.text) else line.text)
                            listOf(t to box)
                        }.orEmpty()
                    }
                }
            }

        val distinct = LinkedHashSet<Char>()
        normalizedTexts.flatten().forEach { t -> t.forEach { distinct.add(it) } }
        wordsPerPage.flatten().forEach { (t, _) -> t.forEach { distinct.add(it) } }
        distinct.add(' ') // Trennzeichen immer verfügbar

        val charset: List<Char> = if (distinct.size <= MAX_DISTINCT) {
            distinct.toList()
        } else {
            require(useFallbackCharsetWhenFull) {
                "Dokument enthält ${distinct.size} verschiedene Zeichen (> $MAX_DISTINCT); " +
                    "Fallback deaktiviert."
            }
            // Fallback: normalisieren + nicht abbildbare Zeichen durch '?' ersetzen.
            distinct.map { ch ->
                val n = Normalizer.normalize(ch.toString())
                if (n.length == 1) n[0] else '?'
            }.toSet().toMutableList().apply { add('?') }.let { set ->
                val list = set.toMutableList()
                // Hinreichend viele Codes reservieren, damit der Ersetzungs-Fallback
                // nie die Codegrenze sprengt (sonst '?' für Überschuss).
                list.take(MAX_DISTINCT)
            }
        }
        val codeOf: Map<Char, Int> = charset.mapIndexed { i, ch -> ch to (FIRST_CODE + i) }.toMap()
        fun encode(text: String): ByteArray {
            val out = ByteArray(text.length)
            text.forEachIndexed { i, ch ->
                val mapped = codeOf[ch] ?: codeOf[Normalizer.normalize(ch.toString()).firstOrNull() ?: '?']
                out[i] = (mapped ?: FIRST_CODE).toByte()
            }
            return out
        }

        // ---- Seiteninhalte (Content Streams) erzeugen
        val pageContents: List<ByteArray> = document.pages.mapIndexed { pi, page ->
            val w = page.imageWidth.coerceAtLeast(1)
            val h = page.imageHeight.coerceAtLeast(1)
            val sb = StringBuilder()
            val img = images.getOrNull(pi)
            if (img != null && img.jpegBytes.isNotEmpty()) {
                sb.append("q ${w} 0 0 ${h} 0 0 cm /Im0 Do Q\n")
            }
            wordsPerPage[pi].forEach { (text, box) ->
                if (text.isBlank()) return@forEach
                val fontSize = box.height.coerceIn(6, 400)
                val approxTextWidth = fontSize * 0.5 * text.length
                val tz = if (approxTextWidth > 0) {
                    (box.width * 100.0 / approxTextWidth).coerceIn(10.0, 600.0)
                } else 100.0
                val y = h - box.bottom
                sb.append("BT /F1 ${fmt(fontSize.toDouble())} Tf 3 Tr ${fmt(tz)} Tz 1 0 0 1 ")
                    .append(fmt(box.left.toDouble())).append(' ').append(fmt(y.toDouble()))
                    .append(" Tm <")
                encode(text).forEach { b -> sb.append("%02X".format(b.toInt() and 0xFF)) }
                sb.append("> Tj ET\n")
            }
            if (wordsPerPage[pi].isEmpty()) {
                // Keine Geometrie: Text zeilenweise am oberen Rand (unsichtbar, aber suchbar).
                normalizedTexts[pi].forEachIndexed { li, t ->
                    if (t.isBlank()) return@forEachIndexed
                    val y = h - 40 - li * 24
                    sb.append("BT /F1 16 Tf 3 Tr 1 0 0 1 24 ").append(fmt(y.toDouble())).append(" Tm <")
                    encode(t).forEach { b -> sb.append("%02X".format(b.toInt() and 0xFF)) }
                    sb.append("> Tj ET\n")
                }
            }
            sb.toString().toByteArray(Charsets.US_ASCII)
        }

        // ---- Objekte zusammensetzen (fortlaufende Nummern)
        val objects = mutableListOf<ByteArray>()
        fun addObject(body: ByteArray): Int {
            objects.add(body)
            return objects.size // 1-basiert
        }
        fun obj(body: String): Int = addObject(body.toByteArray(Charsets.US_ASCII))
        fun streamObj(dictExtra: String, data: ByteArray): Int {
            val head = "<< /Length ${data.size} $dictExtra >>\nstream\n".toByteArray(Charsets.US_ASCII)
            objects.add(head + data + "\nendstream".toByteArray(Charsets.US_ASCII))
            return objects.size
        }

        // Platzhalter: 1 = Catalog, 2 = Pages (Nummern vorab fixieren)
        val catalogIdx = 1
        val pagesIdx = 2
        objects.add(ByteArray(0)) // 1 Catalog (wird zuletzt gefüllt)
        objects.add(ByteArray(0)) // 2 Pages

        val fontObj = obj(
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"
        )
        // ToUnicode-CMap als Stream-Objekt
        val cmap = buildString {
            append("/CIDInit /ProcSet findresource begin\n")
            append("12 dict begin\nbegincmap\n")
            append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
            append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
            append("1 begincodespacerange\n<00> <FF>\nendcodespacerange\n")
            // beginbfchar-Bloecke duerfen hoechstens 100 Eintraege haben (Spec).
            charset.chunked(100).forEach { chunk ->
                val offset = charset.indexOf(chunk.first())
                append(chunk.size).append(" beginbfchar\n")
                chunk.forEachIndexed { j, ch ->
                    val code = FIRST_CODE + offset + j
                    append("<%02X> <%04X>\n".format(code, ch.code))
                }
                append("endbfchar\n")
            }
            append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
        }
        val toUnicodeObj = streamObj("", cmap.toByteArray(Charsets.US_ASCII))
        // Font-Objekt zeigt jetzt auf die CMap (Objekt 3 ersetzen)
        objects[fontObj - 1] = (
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding " +
                "/ToUnicode $toUnicodeObj 0 R >>"
            ).toByteArray(Charsets.US_ASCII)

        val pageObjectIds = mutableListOf<Int>()
        document.pages.forEachIndexed { pi, page ->
            val w = page.imageWidth.coerceAtLeast(1)
            val h = page.imageHeight.coerceAtLeast(1)
            val contentIdx = streamObj("", pageContents[pi])
            val img = images.getOrNull(pi)
            var imageRef = ""
            if (img != null && img.jpegBytes.isNotEmpty()) {
                val iw = img.widthPx.coerceAtLeast(1)
                val ih = img.heightPx.coerceAtLeast(1)
                val steamed = streamObj(
                    "/Type /XObject /Subtype /Image /Width $iw /Height $ih " +
                        "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode",
                    img.jpegBytes,
                )
                imageRef = " /XObject << /Im0 $steamed 0 R >>"
            }
            val pageIdx = obj(
                "<< /Type /Page /Parent $pagesIdx 0 R /MediaBox [0 0 $w $h] " +
                    "/Resources << /Font << /F1 $fontObj 0 R >>$imageRef >> " +
                    "/Contents $contentIdx 0 R >>"
            )
            pageObjectIds += pageIdx
        }

        objects[catalogIdx - 1] = "<< /Type /Catalog /Pages $pagesIdx 0 R >>".toByteArray(Charsets.US_ASCII)
        objects[pagesIdx - 1] = buildString {
            append("<< /Type /Pages /Kids [")
            pageObjectIds.forEach { append("$it 0 R ") }
            append("] /Count ").append(pageObjectIds.size).append(" >>")
        }.toByteArray(Charsets.US_ASCII)

        // ---- Datei mit frisch berechneter xref-Tabelle schreiben
        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n% FolioZero searchable text layer\n".toByteArray(Charsets.US_ASCII))
        val offsets = LongArray(objects.size)
        objects.forEachIndexed { i, body ->
            offsets[i] = out.size().toLong()
            out.write("${i + 1} 0 obj\n".toByteArray(Charsets.US_ASCII))
            out.write(body)
            out.write("\nendobj\n".toByteArray(Charsets.US_ASCII))
        }
        val xrefPos = out.size()
        val pdf = StringBuilder()
        pdf.append("xref\n0 ").append(objects.size + 1).append('\n')
        pdf.append("0000000000 65535 f \n")
        offsets.forEach { pdf.append("%010d 00000 n \n".format(it)) }
        pdf.append("trailer\n<< /Size ").append(objects.size + 1).append(" /Root $catalogIdx 0 R >>\n")
        pdf.append("startxref\n").append(xrefPos).append("\n%%EOF\n")
        out.write(pdf.toString().toByteArray(Charsets.US_ASCII))
        return out.toByteArray()
    }

    private fun fmt(v: Double): String {
        val s = "%.2f".format(v)
        return s.trimEnd('0').trimEnd('.').ifEmpty { "0" }
    }
}
