package dev.foliozero.model

import java.time.Instant
import java.util.UUID

/**
 * Domänenmodell von FolioZero (reines Kotlin/JVM, keine Android-Abhängigkeit).
 *
 * Koordinaten sind immer Pixel im Originalbild der Seite (Ursprung oben links).
 * Jede Einheit besitzt eine stabile ID, damit Editor-Highlighting und Exporte
 * Zeilen/Wörter zuverlässig referenzieren können.
 */

data class Point(val x: Int, val y: Int)

/** Achsenparallele Box (aus Polygonen abgeleitet oder direkt vom Detektor). */
data class BoundingBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)

    /** Polygon (im Uhrzeigersinn, Pixelkoordinaten) aus der Box. */
    fun toPolygon(): List<Point> = listOf(
        Point(left, top), Point(right, top), Point(right, bottom), Point(left, bottom),
    )

    companion object {
        fun ofPolygon(points: List<Point>): BoundingBox {
            require(points.isNotEmpty()) { "Polygon darf nicht leer sein" }
            return BoundingBox(
                left = points.minOf { it.x },
                top = points.minOf { it.y },
                right = points.maxOf { it.x },
                bottom = points.maxOf { it.y },
            )
        }
    }
}

/** Wort mit optionaler Konfidenz (0.0–1.0); null = Engine liefert keine an. */
data class TextWord(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val boundingBox: BoundingBox? = null,
    val confidence: Float? = null,
) {
    init {
        require(confidence == null || confidence in 0f..1f) {
            "confidence muss in 0..1 liegen: $confidence"
        }
    }
}

data class TextLine(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    /** Polygon der Zeile (falls die Engine Geometrie liefert, sonst null). */
    val polygon: List<Point>? = null,
    /** Baseline-Punkte (PAGE-Export), falls vorhanden. */
    val baseline: List<Point>? = null,
    val words: List<TextWord> = emptyList(),
    val confidence: Float? = null,
) {
    val boundingBox: BoundingBox? get() = polygon?.let { BoundingBox.ofPolygon(it) }
}

data class TextRegion(
    val id: String = UUID.randomUUID().toString(),
    val polygon: List<Point>? = null,
    val lines: List<TextLine> = emptyList(),
) {
    val boundingBox: BoundingBox? get() = polygon?.let { BoundingBox.ofPolygon(it) }
}

/** Ein Editor-Layer: diplomatisch (wie gelesen, mit ſ) oder normalisiert. */
enum class TextLayer { DIPLOMATIC, NORMALIZED }

data class Page(
    val id: String = UUID.randomUUID().toString(),
    /** App-privater Dateipfad des (ggf. korrigierten) Seitenbilds. */
    val imagePath: String? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val regions: List<TextRegion> = emptyList(),
    /** Korrektur-Versionen je Layer (älteste zuerst, letzte = aktuell). */
    val corrections: Map<TextLayer, List<String>> = emptyMap(),
    val engineId: String? = null,
) {
    /** Aktueller Text des Layers; fällt auf die zusammengefügten Engine-Zeilen zurück. */
    fun textOf(layer: TextLayer): String {
        corrections[layer]?.lastOrNull()?.let { return it }
        val engineText = regions.flatMap { it.lines }.joinToString("\n") { it.text }
        return if (layer == TextLayer.NORMALIZED) Normalizer.normalize(engineText) else engineText
    }
}

data class Document(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val pages: List<Page> = emptyList(),
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now(),
)

/** Welche Erkennung lief — für Diagnostics-Seite und Exporte (Creator-Felder). */
enum class OcrEngineId(val displayName: String) {
    PP_OCR_V5_ONNX("PP-OCRv5 Mobile (ONNX Runtime)"),
    TESSERACT("Tesseract 5 (Tesseract4Android)"),
    LLAMA_CPP_VLM("llama.cpp / libmtmd (GGUF)"),
    SERVER_BRIDGE("Server-Bridge (selbstgehostet)"),
    FAKE_FIXTURE("Fixture-Engine (Tests/Demo)"),
}

/** Manifest eines optional herunterladbaren Modellpakets. */
data class ModelManifest(
    val id: String,
    val displayName: String,
    /** SPDX-Bezeichner oder "CC-BY-SA-4.0" (Anzeige/Badge im Modell-Manager). */
    val license: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    /** SHA-256 (lowercase hex) oder null, wenn noch nicht verifiziert (TODO). */
    val sha256: String? = null,
    /** Grobe RAM-Schätzung in Byte (Anzeige + VLM-Guard). */
    val ramEstimateBytes: Long = 0,
    /** true = muss aus der APK fernbleiben und wird nur per Download instal. */
    val externalDownloadOnly: Boolean = false,
    /** Zweckbeschreibung (DE/EN-Anzeige erfolgt in der UI über den Key). */
    val purposeKey: String,
    /** Datei(en) im Paket, z. B. det+rec oder text+mmproj. */
    val files: List<String>,
) {
    val licenseNeedsAttributionDialog: Boolean
        get() = license.contains("CC-BY-SA", ignoreCase = true) ||
            license.contains("CC BY-SA", ignoreCase = true)
}

/**
 * Diplomatisch ↔ normalisiert.
 *
 * Normalisierung ist *verlustbehaftet dokumentiert*: langes ſ wird zu s,
 * das Rotunda ꝛ (U+A755) zu r, typografische Ligaturen (ﬀ ﬁ ﬂ ﬃ ﬄ) werden
 * aufgelöst, das historische ß bleibt ß (modern korrekt). Der diplomatische
 * Text bleibt unverändert als eigener Layer erhalten.
 */
object Normalizer {
    private val replacements: List<Pair<String, String>> = listOf(
        "ſ" to "s",          // U+017F long s
        "ꝛ" to "r",          // U+A755 rotunda
        "ﬀ" to "ff",         // U+FB00
        "ﬁ" to "fi",         // U+FB01
        "ﬂ" to "fl",         // U+FB02
        "ﬃ" to "ffi",        // U+FB03
        "ﬄ" to "ffl",        // U+FB04
        "ﬅ" to "st",         // U+FB05
        "ﬆ" to "st",         // U+FB06
    )

    fun normalize(text: String): String {
        var out = text
        for ((from, to) in replacements) out = out.replace(from, to)
        return out
    }

    /** Standard-Ersatz für [unleserlich] — wird in der Sonderzeichen-Leiste angeboten. */
    const val ILLEGIBLE_MARKER = "[unleserlich]"
}
