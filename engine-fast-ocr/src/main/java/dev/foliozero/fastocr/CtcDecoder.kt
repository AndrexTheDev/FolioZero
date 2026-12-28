package dev.foliozero.fastocr

/**
 * Greedy-CTC-Decodierung für PP-OCRv5 (rein Kotlin, JVM-testbar).
 *
 * Ablauf wie im offiziellen PostProcess: Argmax pro Zeitschritt,
 * wiederholte Token kollabieren, Blanks (Index 0) entfernen.
 * Konfidenz = mittlere Softmax-Wahrscheinlichkeit der emittierten
 * Zeichen (erste Position jedes Runs; Blanks zählen nicht).
 *
 * [dictionary] enthält das Zeichen pro Index, wobei Index 0 der
 * Blank ist (Platzhalter aus `inference.yml: character_dict`).
 */
object CtcDecoder {

    data class Decoded(val text: String, val confidence: Float)

    fun decode(probs: List<FloatArray>, dictionary: List<String>, blankIndex: Int = 0): Decoded {
        require(dictionary.isNotEmpty()) { "Dictionary darf nicht leer sein" }
        val chars = ArrayList<String>()
        var confidenceSum = 0.0
        var lastIndex = -1
        for (step in probs) {
            var bestIndex = 0
            var bestValue = step[0]
            for (i in 1 until step.size) {
                if (step[i] > bestValue) {
                    bestValue = step[i]
                    bestIndex = i
                }
            }
            if (bestIndex != lastIndex) {
                if (bestIndex != blankIndex) {
                    val token = dictionary.getOrElse(bestIndex) { "" }
                    if (token.isNotEmpty()) {
                        chars.add(token)
                        confidenceSum += bestValue.toDouble()
                    }
                }
                lastIndex = bestIndex
            }
        }
        val confidence = if (chars.isEmpty()) 0f else (confidenceSum / chars.size).toFloat()
        return Decoded(chars.joinToString(""), confidence.coerceIn(0f, 1f))
    }

    /** Wie [decode], aber Eingabe sind bereits Logits (Softmax wird intern angewandt). */
    fun decodeLogits(logits: List<FloatArray>, dictionary: List<String>, blankIndex: Int = 0): Decoded {
        val probs = logits.map { softmax(it) }
        return decode(probs, dictionary, blankIndex)
    }

    fun softmax(values: FloatArray): FloatArray {
        if (values.isEmpty()) return values
        var max = values[0]
        for (v in values) if (v > max) max = v
        val out = FloatArray(values.size)
        var sum = 0.0
        for (i in values.indices) {
            out[i] = kotlin.math.exp((values[i] - max).toDouble()).toFloat()
            sum += out[i]
        }
        if (sum <= 0.0) return out
        for (i in out.indices) out[i] = (out[i] / sum).toFloat()
        return out
    }

    /**
     * Extrahiert `character_dict` aus einer PP-OCR-`inference.yml`.
     * Minimal-Parser (bewusst ohne YAML-Library): findet den Block
     * `character_dict:` und sammelt nachfolgende `- …`-Listenitems,
     * bis eine Zeile dedentet. Quotes ('x' / "x") werden entfernt.
     * Vor dem ersten Token wird der Blank-Platzhalter ergänzt, falls
     * die yml ihn nicht bereits enthält (PP-OCR führt ihn als erstes
     * Item, oft wörtlich "blank").
     */
    fun parseCharacterDict(yml: String): List<String> {
        val lines = yml.lines()
        var start = -1
        var indent = -1
        for ((idx, line) in lines.withIndex()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("character_dict:")) {
                start = idx
                indent = line.length - line.trimStart().length
                break
            }
        }
        if (start < 0) return emptyList()
        val result = mutableListOf<String>()
        for (i in start + 1 until lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val curIndent = line.length - line.trimStart().length
            if (!trimmed.startsWith("-")) {
                if (curIndent <= indent) break else continue
            }
            var token = trimmed.removePrefix("-").trim()
            if (token.startsWith("'") && token.endsWith("'") && token.length >= 2) {
                token = token.substring(1, token.length - 1)
            } else if (token.startsWith("\"") && token.endsWith("\"") && token.length >= 2) {
                token = token.substring(1, token.length - 1)
            }
            result.add(token)
        }
        // Blank zuerst (Index 0), falls die Liste nicht schon damit beginnt.
        if (result.isEmpty() || result.first() != "blank") {
            result.add(0, "blank")
        }
        return result
    }
}

/** Sortierung von Detektions-Boxen in Leserichtung (Zeilen clustern). */
object ReadingOrder {
    /**
     * @param lineToleranceFaktor Y-Toleranz als Anteil der Boxhöhe (0.6).
     */
    fun sort(boxes: List<dev.foliozero.model.BoundingBox>, lineToleranceFaktor: Float = 0.6f): List<dev.foliozero.model.BoundingBox> {
        if (boxes.isEmpty()) return boxes
        val sorted = boxes.sortedWith(compareBy({ it.top }, { it.left }))
        val lines = mutableListOf<MutableList<dev.foliozero.model.BoundingBox>>()
        for (box in sorted) {
            val line = lines.firstOrNull { existing ->
                val ref = existing.first()
                val tolerance = maxOf(ref.height, box.height) * lineToleranceFaktor
                kotlin.math.abs(box.top - ref.top) <= tolerance ||
                    (box.top + box.bottom) / 2 in (ref.top - tolerance).toInt()..(ref.bottom + tolerance).toInt()
            }
            if (line != null) line.add(box) else lines.add(mutableListOf(box))
        }
        return lines.sortedBy { it.minOf { b -> b.top } }
            .flatMap { it.sortedBy { b -> b.left } }
    }
}

/**
 * Vereinfachte DB-Postprocess-Alternative in reinem Kotlin:
 * Schwellenwert auf der Wahrscheinlichkeitskarte + Connected Components
 * (4-Nachbarschaft, iteratives Flood-Fill) → Boxen. Das ist **nicht** das
 * originale DB-Postprocess-Verfahren (Shrink/Expansion); es liefert für
 * PP-OCRv5 brauchbare Zeilenboxen und ist deterministisch testbar.
 * TODO (Gerät): gegen offizielle DB-Parameter (thresh 0.3, box_thresh 0.6,
 * unclip 1.5) aus inference.yml abgleichen.
 */
object DetectionBoxes {

    fun boxesFromProbabilityMap(
        probs: FloatArray,
        width: Int,
        height: Int,
        threshold: Float = 0.3f,
        minAreaPx: Int = 100,
        scaleToOriginalX: Float = 1f,
        scaleToOriginalY: Float = 1f,
    ): List<dev.foliozero.model.BoundingBox> {
        require(probs.size == width * height) { "Map passt nicht zu ${width}x${height}" }
        val visited = BooleanArray(probs.size)
        val boxes = mutableListOf<dev.foliozero.model.BoundingBox>()
        val stack = IntArray(probs.size)
        for (start in probs.indices) {
            if (visited[start] || probs[start] < threshold) continue
            var sp = 0
            stack[sp++] = start
            visited[start] = true
            var minX = Int.MAX_VALUE; var maxX = Int.MIN_VALUE
            var minY = Int.MAX_VALUE; var maxY = Int.MIN_VALUE
            var area = 0
            while (sp > 0) {
                val cur = stack[--sp]
                val x = cur % width
                val y = cur / width
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                area++
                if (x > 0) {
                    val n = cur - 1
                    if (!visited[n] && probs[n] >= threshold) { visited[n] = true; stack[sp++] = n }
                }
                if (x + 1 < width) {
                    val n = cur + 1
                    if (!visited[n] && probs[n] >= threshold) { visited[n] = true; stack[sp++] = n }
                }
                if (y > 0) {
                    val n = cur - width
                    if (!visited[n] && probs[n] >= threshold) { visited[n] = true; stack[sp++] = n }
                }
                if (y + 1 < height) {
                    val n = cur + width
                    if (!visited[n] && probs[n] >= threshold) { visited[n] = true; stack[sp++] = n }
                }
            }
            if (area >= minAreaPx) {
                boxes.add(
                    dev.foliozero.model.BoundingBox(
                        left = (minX * scaleToOriginalX).toInt(),
                        top = (minY * scaleToOriginalY).toInt(),
                        right = (maxX * scaleToOriginalX).toInt(),
                        bottom = (maxY * scaleToOriginalY).toInt(),
                    ),
                )
            }
        }
        return ReadingOrder.sort(boxes)
    }
}
