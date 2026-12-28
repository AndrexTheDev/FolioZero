package dev.foliozero.imaging

import dev.foliozero.model.Point
import kotlin.math.abs

/**
 * Reine Geometrie für die Dokumentenkorrektur (JVM-testbar, ohne OpenCV).
 *
 * [homography] berechnet die 3x3-Perspektivmatrix, die Quad(src) auf
 * Quad(dst) abbildet (DLT mit h22 = 1, Gauss-Elimination). Quad-Ecken
 * werden in konsistenter Reihenfolge erwartet: TL, TR, BR, BL.
 */
object PerspectiveMath {

    /** 3x3-Matrix (row-major, 9 Werte), bildet (x, y, 1) perspektivisch ab. */
    data class Homography(val m: DoubleArray) {
        init { require(m.size == 9) }

        fun map(p: Point): Point {
            val x = p.x.toDouble(); val y = p.y.toDouble()
            val w = m[6] * x + m[7] * y + m[8]
            require(abs(w) > 1e-9) { "Entartete Homographie (w≈0) bei $p" }
            val nx = (m[0] * x + m[1] * y + m[2]) / w
            val ny = (m[3] * x + m[4] * y + m[5]) / w
            return Point(Math.round(nx).toInt(), Math.round(ny).toInt())
        }

        override fun equals(other: Any?): Boolean =
            other is Homography && m.contentEquals(other.m)

        override fun hashCode(): Int = m.contentHashCode()
    }

    fun homography(src: List<Point>, dst: List<Point>): Homography {
        require(src.size == 4 && dst.size == 4) { "Quad braucht genau 4 Ecken" }
        // Unbekannte h0..h7 (h8=1). Pro Punkt 2 Gleichungen:
        // x' = (h0 x + h1 y + h2) / (h6 x + h7 y + 1)
        // y' = (h3 x + h4 y + h5) / (h6 x + h7 y + 1)
        val a = Array(8) { DoubleArray(9) }
        var row = 0
        for (i in 0..3) {
            val (x, y) = src[i].x.toDouble() to src[i].y.toDouble()
            val (xp, yp) = dst[i].x.toDouble() to dst[i].y.toDouble()
            a[row++] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -xp * x, -xp * y, xp)
            a[row++] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -yp * x, -yp * y, yp)
        }
        val h = solve(a)
        return Homography(doubleArrayOf(h[0], h[1], h[2], h[3], h[4], h[5], h[6], h[7], 1.0))
    }

    private fun solve(a0: Array<DoubleArray>): DoubleArray {
        val n = 8
        val a = a0.map { it.copyOf() }.toTypedArray()
        for (col in 0 until n) {
            // Pivot: betragsmäßig größte Zeile in dieser Spalte
            var pivot = col
            var best = abs(a[col][col])
            for (r in col + 1 until n) {
                val v = abs(a[r][col])
                if (v > best) { best = v; pivot = r }
            }
            require(best > 1e-12) { "Singuläres Quad — Ecken kollinear/identisch?" }
            if (pivot != col) {
                val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
            }
            val div = a[col][col]
            for (j in col..n) a[col][j] /= div
            for (r in 0 until n) {
                if (r == col) continue
                val factor = a[r][col]
                if (factor == 0.0) continue
                for (j in col..n) a[r][j] -= factor * a[col][j]
            }
        }
        return DoubleArray(n) { a[it][n] }
    }

    /**
     * Rechteckige Zielgröße aus einem Quell-Quad: Breite/Höhe = längere
     * der beiden gegenüberliegenden Kanten (gerundet, mind. 1).
     */
    fun rectifiedSize(quad: List<Point>): Pair<Int, Int> {
        require(quad.size == 4)
        fun dist(a: Point, b: Point): Double {
            val dx = (a.x - b.x).toDouble(); val dy = (a.y - b.y).toDouble()
            return kotlin.math.sqrt(dx * dx + dy * dy)
        }
        val w = maxOf(dist(quad[0], quad[1]), dist(quad[3], quad[2]))
        val h = maxOf(dist(quad[0], quad[3]), dist(quad[1], quad[2]))
        return maxOf(1, Math.round(w).toInt()) to maxOf(1, Math.round(h).toInt())
    }

    /**
     * Ziel-Quad (TL, TR, BR, BL) für ein Bild der Breite/Höhe.
     */
    fun rectifiedQuad(width: Int, height: Int): List<Point> = listOf(
        Point(0, 0), Point(width - 1, 0), Point(width - 1, height - 1), Point(0, height - 1),
    )

    /** Erkennung „Doppelseite": Breite deutlich größer als Höhe (Buch-Scan quer). */
    fun looksLikeSpread(width: Int, height: Int): Boolean =
        width > height * 1.35

    enum class SpreadPart { LEFT, RIGHT, FULL }

    /** Quell-Rechteck (left, top, right, bottom exklusiv) eines Spread-Teils. */
    data class CropRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /**
     * Mittellinie einer Doppelseite schätzen: Mittelpunkt plus kleine
     * Suche nach der schmalsten vertikalen Dunkel-Spalte um die Mitte
     * (±8 % Breite). [columnDarkness] muss für x in [0,width) den
     * Durchschnitts-Dunkelheitswert (0..255) der Spalte liefern.
     * Ergebnis ist x der Trennlinie.
     */
    fun findSpreadCenter(width: Int, columnDarkness: (Int) -> Int): Int {
        val mid = width / 2
        val window = (width * 0.08).toInt().coerceAtLeast(1)
        var bestX = mid
        var bestVal = Int.MAX_VALUE
        for (x in (mid - window).coerceAtLeast(1) until (mid + window).coerceAtMost(width - 1)) {
            val v = columnDarkness(x)
            if (v < bestVal) { bestVal = v; bestX = x }
        }
        return bestX
    }

    fun cropForSpread(width: Int, height: Int, centerX: Int, part: SpreadPart): CropRect =
        when (part) {
            SpreadPart.LEFT -> CropRect(0, 0, centerX.coerceIn(1, width - 1), height)
            SpreadPart.RIGHT -> CropRect(centerX.coerceIn(1, width - 1), 0, width, height)
            SpreadPart.FULL -> CropRect(0, 0, width, height)
        }
}
