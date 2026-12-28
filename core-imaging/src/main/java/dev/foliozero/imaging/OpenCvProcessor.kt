package dev.foliozero.imaging

import android.graphics.Bitmap
import dev.foliozero.model.Point as ModelPoint
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * OpenCV-Vorverarbeitung (Android):
 * - Dokumentenquad finden (Grau → Blur → Canny → Konturen → größtes
 *   4-Eck per approxPolyDP),
 * - perspektivisch entzerren (Homographie aus [PerspectiveMath]),
 * - optional binarisieren (adaptive Schwelle) / Graustufen + Kontrast.
 *
 * Läuft nur auf Android-Gerät; reine Mathematik in [PerspectiveMath]
 * ist JVM-getestet. Alle Mat-Objekte werden in `use` freigegeben.
 */
object OpenCvProcessor {

    /** Findet das Dokumenten-Viereck (TL, TR, BR, BL) oder null. */
    fun findDocumentQuad(bitmap: Bitmap): List<ModelPoint>? {
        val src = Mat()
        try {
            Utils.bitmapToMat(bitmap, src)
            val gray = Mat()
            val blur = Mat()
            val edges = Mat()
            try {
                Imgproc.cvtColor(src, gray, Imgproc.COLOR_RGBA2GRAY)
                Imgproc.GaussianBlur(gray, blur, Size(5.0, 5.0), 0.0)
                Imgproc.Canny(blur, edges, 75.0, 200.0)
                val contours = mutableListOf<MatOfPoint>()
                val hierarchy = Mat()
                try {
                    Imgproc.findContours(edges, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
                    var best: MatOfPoint2f? = null
                    var bestArea = 0.0
                    for (contour in contours) {
                        val peri = Imgproc.arcLength(MatOfPoint2f(*contour.toArray()), true)
                        val approx = MatOfPoint2f()
                        Imgproc.approxPolyDP(MatOfPoint2f(*contour.toArray()), approx, 0.02 * peri, true)
                        val area = Imgproc.contourArea(approx)
                        if (approx.toArray().size == 4 && area > bestArea) {
                            bestArea = area
                            best = approx
                        } else {
                            approx.release()
                        }
                        contour.release()
                    }
                    hierarchy.release()
                    val quad = best?.toArray()?.map { ModelPoint(it.x.toInt(), it.y.toInt()) }
                    best?.release()
                    return quad?.let { orderQuad(it) }
                } catch (t: Throwable) {
                    hierarchy.release()
                    throw t
                }
            } finally {
                gray.release(); blur.release(); edges.release()
            }
        } finally {
            src.release()
        }
    }

    /** Sortiert 4 Punkte auf TL/TR/BR/BL (Summen-/Differenz-Heuristik). */
    fun orderQuad(points: List<ModelPoint>): List<ModelPoint> {
        require(points.size == 4)
        val sortedBySum = points.sortedBy { it.x + it.y }
        val tl = sortedBySum.first()
        val br = sortedBySum.last()
        val remaining = points.filter { it !== tl && it !== br }.toMutableList()
        // TR hat größte (x - y)-Differenz, BL kleinste.
        val tr = remaining.maxByOrNull { it.x - it.y } ?: remaining.first()
        val bl = remaining.firstOrNull { it !== tr } ?: remaining.last()
        return listOf(tl, tr, br, bl)
    }

    /** Entzerrt das Quad in ein achsenparalleles Bitmap. */
    fun warpPerspective(bitmap: Bitmap, quad: List<ModelPoint>): Bitmap {
        val (w, h) = PerspectiveMath.rectifiedSize(quad)
        val src = Mat()
        val dstMat = Mat()
        try {
            Utils.bitmapToMat(bitmap, src)
            val srcPts = MatOfPoint2f(*quad.map { org.opencv.core.Point(it.x.toDouble(), it.y.toDouble()) }.toTypedArray())
            val dst = PerspectiveMath.rectifiedQuad(w, h)
            val dstPts = MatOfPoint2f(*dst.map { org.opencv.core.Point(it.x.toDouble(), it.y.toDouble()) }.toTypedArray())
            try {
                val m = Imgproc.getPerspectiveTransform(srcPts, dstPts)
                try {
                    Imgproc.warpPerspective(src, dstMat, m, Size(w.toDouble(), h.toDouble()))
                } finally {
                    m.release()
                }
            } finally {
                srcPts.release(); dstPts.release()
            }
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(dstMat, out)
            return out
        } finally {
            src.release(); dstMat.release()
        }
    }

    /** Graustufen + optionale adaptive Binarisierung (für Druck-OCR). */
    fun toGrayscale(bitmap: Bitmap, binarize: Boolean = false): Bitmap {
        val src = Mat()
        val outMat = Mat()
        try {
            Utils.bitmapToMat(bitmap, src)
            val gray = Mat()
            try {
                Imgproc.cvtColor(src, gray, Imgproc.COLOR_RGBA2GRAY)
                if (binarize) {
                    Imgproc.adaptiveThreshold(gray, outMat, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, 31, 15.0)
                    // Zurück nach ARGB, damit alle Engines dasselbe Format sehen.
                    Imgproc.cvtColor(outMat, outMat, Imgproc.COLOR_GRAY2RGBA)
                } else {
                    Imgproc.cvtColor(gray, outMat, Imgproc.COLOR_GRAY2RGBA)
                }
            } finally {
                gray.release()
            }
            val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(outMat, out)
            return out
        } finally {
            src.release(); outMat.release()
        }
    }

    /** Einfacher Doppelseiten-Split auf Bitmap-Ebene (LEFT/RIGHT). */
    fun crop(bitmap: Bitmap, rect: PerspectiveMath.CropRect): Bitmap =
        Bitmap.createBitmap(bitmap, rect.left, rect.top, rect.right - rect.left, rect.bottom - rect.top)

    /** Spalten-Dunkelheit (0..255) als Grundlage für die Mittellinien-Suche. */
    fun columnDarkness(bitmap: Bitmap, x: Int): Int {
        val mid = bitmap.height / 2
        val y0 = (mid - 50).coerceAtLeast(0)
        val y1 = (mid + 50).coerceAtMost(bitmap.height - 1)
        var sum = 0
        var count = 0
        var y = y0
        while (y <= y1) {
            val px = bitmap.getPixel(x, y)
            val lum = (0.299 * ((px shr 16) and 0xFF) + 0.587 * ((px shr 8) and 0xFF) + 0.114 * (px and 0xFF)).toInt()
            sum += 255 - lum
            count++
            y += 10
        }
        return if (count == 0) 0 else sum / count
    }

}
