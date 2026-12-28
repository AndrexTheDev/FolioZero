package dev.foliozero.imaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * CameraX-Capture-Helfer (Phase 2-Gerüst):
 * - Live-Vorschau (Preview) + Foto (ImageCapture) an die Rückkamera,
 * - Drehung aus EXIF-/Sensor-Rotation wird auf die Bitmap angewendet,
 * - Ergebnis wird als JPEG in eine app-private Datei geschrieben
 *   (kein Scoped-Storage-Umweg für Engines).
 *
 * Die Compose-Vorschau (`AndroidView(PreviewView)`) verdrahtet die App;
 * diese Klasse hält nur den Geräte-/Capture-Lebenszyklus.
 */
class CameraCapture(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
) {
    private var imageCapture: ImageCapture? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    /** Bindet Preview (+ Capture) an den Lebenszyklus und zeigt sie in [previewView]. */
    fun bind(previewView: androidx.camera.view.PreviewView, onReady: () -> Unit = {}) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener(
            {
                val provider = providerFuture.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                imageCapture = capture
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    capture,
                )
                onReady()
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    /** Nimmt ein Foto auf und liefert die gedrehte Bitmap (Haupt-Thread-frei via Executor). */
    suspend fun takePicture(): Bitmap = suspendCancellableCoroutine { cont ->
        val capture = imageCapture ?: run {
            cont.resumeWithException(IllegalStateException("Kamera ist nicht gebunden"))
            return@suspendCancellableCoroutine
        }
        val tmp = File.createTempFile("foliozero-capture-", ".jpg", context.cacheDir)
        val output = ImageCapture.OutputFileOptions.Builder(tmp).build()
        capture.takePicture(
            output,
            executor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    try {
                        val bitmap = BitmapFactory.decodeFile(tmp.absolutePath) ?: run {
                            cont.resumeWithException(IllegalStateException("Capture-Datei unlesbar"))
                            return
                        }
                        val rotation = readExifRotationDegrees(tmp)
                        val rotated = if (rotation != 0) {
                            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                                .also { if (it !== bitmap) bitmap.recycle() }
                        } else {
                            bitmap
                        }
                        if (cont.isActive) cont.resume(rotated)
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    } finally {
                        tmp.delete()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    if (cont.isActive) cont.resumeWithException(exception)
                }
            },
        )
        cont.invokeOnCancellation { executor.shutdown() }
    }

    /** Schreibt eine Bitmap als JPEG in eine app-private Datei (Engine-input). */
    fun saveBitmapToPrivateFile(bitmap: Bitmap, directory: File, name: String = "scan-${System.currentTimeMillis()}.jpg"): File {
        directory.mkdirs()
        val out = File(directory, name)
        FileOutputStream(out).use { stream ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)
        }
        return out
    }

    fun release() {
        cameraProvider?.unbindAll()
        executor.shutdown()
    }

    private fun readExifRotationDegrees(file: File): Int = try {
        val exif = android.media.ExifInterface(file.absolutePath)
        when (
            exif.getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL,
            )
        ) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (t: Throwable) {
        0
    }
}
