package dev.foliozero.imaging

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Seiten-Rendering für PDF-Import.
 *
 * Default: Plattform-`PdfRenderer` (API 21+, keine Native-Lib → keine
 * 16-KB-Alignment-Haftung). PdfiumAndroidKt (Apache-2.0) wird erst nach
 * nachgewiesenem 16-KB-Alignment seiner `.so` hinter dieselbe Schnittstelle
 * geschaltet (docs/DEVICE_TEST_CHECKLIST.md). Schnittstelle bleibt stabil.
 */
interface PdfPageRenderer {
    /** Rendert Seite [pageIndex] mit Zielbreite [targetWidthPx] (Höhe proportional). */
    fun renderPage(pdfFile: File, pageIndex: Int, targetWidthPx: Int = 2000): RenderedPage

    fun pageCount(pdfFile: File): Int

    data class RenderedPage(val bitmap: Bitmap, val pageIndex: Int)
}

class PlatformPdfPageRenderer : PdfPageRenderer {

    override fun pageCount(pdfFile: File): Int =
        withRenderer(pdfFile) { it.pageCount }

    override fun renderPage(pdfFile: File, pageIndex: Int, targetWidthPx: Int): PdfPageRenderer.RenderedPage {
        return withRenderer(pdfFile) { renderer ->
            require(pageIndex in 0 until renderer.pageCount) {
                "Seite $pageIndex ausserhalb 0..${renderer.pageCount - 1}"
            }
            renderer.openPage(pageIndex).use { page ->
                val scale = targetWidthPx.toFloat() / page.width.coerceAtLeast(1)
                val w = targetWidthPx.coerceAtLeast(1)
                val h = (page.height * scale).toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                page.render(
                    bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
                )
                PdfPageRenderer.RenderedPage(bitmap, pageIndex)
            }
        }
    }

    private inline fun <T> withRenderer(file: File, block: (PdfRenderer) -> T): T {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer -> return block(renderer) }
        }
    }
}

/**
 * TODO (Gerät, Phase 2): `PdfiumPdfPageRenderer` auf Basis von
 * PdfiumAndroidKt 2.0.3 (io.legere:pdfiumandroid). Vor Aktivierung:
 * 1. AAR-.so-Alignment prüfen (readelf LOAD ALIGN >= 2^14).
 * 2. API gegen 2.0.3-AAR verifizieren (PdfiumCoreKt/PdfDocummentK).
 * 3. Vergleichs-Rendering gegen PlatformPdfPageRenderer (Gleichheitstest).
 * Bis dahin bleibt diese Klasse bewusst leer — die Plattform-Implementierung
 * erfüllt die Schnittstelle vollständig.
 */
class PdfiumPdfPageRendererPlaceholder
