package dev.foliozero.fastocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.foliozero.engine.EngineCapabilities
import dev.foliozero.engine.EngineProgress
import dev.foliozero.engine.OcrEngine
import dev.foliozero.engine.OcrOptions
import dev.foliozero.engine.OcrResult
import dev.foliozero.engine.PageImageRef
import dev.foliozero.engine.ProgressBus
import dev.foliozero.model.BoundingBox
import dev.foliozero.model.OcrEngineId
import dev.foliozero.model.TextLine
import dev.foliozero.model.TextRegion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PP-OCRv5-Mobile-Engine auf ONNX Runtime (Stufe 1).
 *
 * Pipeline:
 * 1. Detektion: Bild auf max. 960 px (Vielfaches von 32) skalieren,
 *    normalisieren ((px/255 − 0.5) / 0.5), CHW-Tensor → Wahrscheinlichkeits-
 *    karte → [DetectionBoxes] → Boxen in Originalkoordinaten.
 * 2. Erkennung pro Box: Crop, Höhe 48, Breite proportional (max. 320,
 *    auf 8 gerundet), gleiche Normalisierung → [CtcDecoder].
 *
 * Die ONNX-Modelle sind offizielle PaddlePaddle-Exporte (Apache-2.0,
 * nutzerinstalliert, siehe ModelCatalog). Dictionary/Dateinamen werden
 * aus dem Modellordner gelesen (`inference.yml`, *.onnx).
 *
 * TODO (Gerät, Phase 3): Konstanten (mean/std, Input-Name „x", Max-Größen)
 * gegen die jeweilige `inference.yml` des geladenen Pakets verifizieren;
 * DB-Postprocess ggf. durch offizielles Verfahren ersetzen (DetectionBoxes).
 */
class PpOcrOnnxEngine(
    private val detModelPath: String,
    private val recModelPath: String,
    private val dictionary: List<String>,
    private val threads: Int = 4,
) : OcrEngine {

    override val id: OcrEngineId = OcrEngineId.PP_OCR_V5_ONNX

    override val capabilities = EngineCapabilities(
        supportsPageLevel = false,
        supportsLineBoxes = true,
        supportsWordBoxes = false,
        supportsWordConfidence = false,
        streamsTokens = false,
        approxRamBytes = 150_000_000,
    )

    private val bus = ProgressBus()
    override fun progress(): Flow<EngineProgress> = bus.flow

    override suspend fun recognize(image: PageImageRef, options: OcrOptions): OcrResult =
        withContext(Dispatchers.Default) {
            val start = System.nanoTime()
            bus.emit(EngineProgress.Preparing("PP-OCRv5 ONNX"))
            val bitmap = BitmapFactory.decodeFile(image.filePath)
                ?: throw IllegalArgumentException("Bild nicht lesbar: ${image.filePath}")
            try {
                val env = OrtEnvironment.getEnvironment()
                val sessionOptions = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(if (options.threads > 0) options.threads else threads)
                }
                env.createSession(detModelPath, sessionOptions).use { detSession ->
                    env.createSession(recModelPath, sessionOptions).use { recSession ->
                        detect(env, detSession, bitmap).let { boxes ->
                            coroutineContext.ensureActive()
                            val lines = mutableListOf<TextLine>()
                            boxes.forEachIndexed { idx, box ->
                                coroutineContext.ensureActive()
                                val decoded = recognizeBox(env, recSession, bitmap, box)
                                if (decoded != null && decoded.text.isNotBlank()) {
                                    lines += TextLine(
                                        text = decoded.text,
                                        polygon = box.toPolygon(),
                                        confidence = decoded.confidence,
                                    )
                                }
                                bus.emit(EngineProgress.DecodedLines(idx + 1, boxes.size))
                            }
                            val elapsed = (System.nanoTime() - start) / 1_000_000
                            bus.emit(EngineProgress.Done(elapsed))
                            OcrResult(
                                engineId = id,
                                regions = if (lines.isEmpty()) emptyList() else listOf(
                                    TextRegion(lines = lines),
                                ),
                                durationMs = elapsed,
                                modelName = "PP-OCRv5-mobile (onnx)",
                            )
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }

    // ---------------------------------------------------------------- Detektion

    private fun detect(
        env: OrtEnvironment,
        session: OrtSession,
        bitmap: Bitmap,
    ): List<BoundingBox> {
        val maxSide = 960
        val scale = min(
            maxSide.toFloat() / bitmap.width,
            maxSide.toFloat() / bitmap.height,
        ).coerceAtMost(1f)
        val dstW = ((bitmap.width * scale) / 32).roundToInt().coerceAtLeast(1) * 32
        val dstH = ((bitmap.height * scale) / 32).roundToInt().coerceAtLeast(1) * 32
        val resized = Bitmap.createScaledBitmap(bitmap, dstW, dstH, true)
        try {
            val inputName = session.inputNames.first()
            val pixels = IntArray(dstW * dstH)
            resized.getPixels(pixels, 0, dstW, 0, 0, dstW, dstH)
            val chw = FloatArray(3 * dstW * dstH)
            fillNormalizedCHW(pixels, chw, dstW, dstH)
            val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(chw), longArrayOf(1, 3, dstH.toLong(), dstW.toLong()))
            tensor.use {
                session.run(mapOf(inputName to tensor)).use { output ->
                    val result = output.get(0) as OnnxTensor
                    val buffer = result.floatBuffer
                    buffer.rewind()
                    val probs = FloatArray(buffer.remaining())
                    buffer.get(probs)
                    // Det-Ausgabe ist [1,1,H,W] der Eingabegröße.
                    return DetectionBoxes.boxesFromProbabilityMap(
                        probs = probs,
                        width = dstW,
                        height = dstH,
                        threshold = 0.3f,
                        minAreaPx = 30,
                        scaleToOriginalX = bitmap.width.toFloat() / dstW,
                        scaleToOriginalY = bitmap.height.toFloat() / dstH,
                    ).map { box ->
                        BoundingBox(
                            left = box.left.coerceIn(0, bitmap.width - 1),
                            top = box.top.coerceIn(0, bitmap.height - 1),
                            right = box.right.coerceIn(0, bitmap.width - 1),
                            bottom = box.bottom.coerceIn(0, bitmap.height - 1),
                        )
                    }.filter { it.width > 4 && it.height > 4 }
                }
            }
        } finally {
            if (resized !== bitmap && !resized.isRecycled) resized.recycle()
        }
    }

    // ---------------------------------------------------------------- Erkennung

    private fun recognizeBox(
        env: OrtEnvironment,
        session: OrtSession,
        bitmap: Bitmap,
        box: BoundingBox,
    ): CtcDecoder.Decoded? {
        val cropW = box.width.coerceAtLeast(1)
        val cropH = box.height.coerceAtLeast(1)
        val crop = Bitmap.createBitmap(bitmap, box.left, box.top, cropW, cropH)
        try {
            val targetH = 48
            val targetW = (targetH.toFloat() * cropW / cropH).roundToInt().coerceIn(32, 320)
            val alignedW = ((targetW + 7) / 8) * 8
            val resized = Bitmap.createScaledBitmap(crop, alignedW, targetH, true)
            try {
                val pixels = IntArray(alignedW * targetH)
                resized.getPixels(pixels, 0, alignedW, 0, 0, alignedW, targetH)
                val chw = FloatArray(3 * alignedW * targetH)
                // Rec-Normalisierung ist in PP-OCR identisch zur Det (0.5/0.5).
                fillNormalizedCHW(pixels, chw, alignedW, targetH)
                val inputName = session.inputNames.first()
                val tensor = OnnxTensor.createTensor(
                    env, FloatBuffer.wrap(chw),
                    longArrayOf(1, 3, targetH.toLong(), alignedW.toLong()),
                )
                tensor.use {
                    session.run(mapOf(inputName to tensor)).use { output ->
                        val result = output.get(0) as OnnxTensor
                        val buffer = result.floatBuffer
                        buffer.rewind()
                        val data = FloatArray(buffer.remaining())
                        buffer.get(data)
                        // Ausgabe [1, T, C]: T Zeitschritte je C Klassen.
                        val classes = dictionary.size
                        if (classes == 0 || data.isEmpty()) return null
                        val steps = data.size / classes
                        val rows = List(steps) { t ->
                            data.copyOfRange(t * classes, (t + 1) * classes)
                        }
                        return CtcDecoder.decode(rows, dictionary)
                    }
                }
            } finally {
                if (!resized.isRecycled) resized.recycle()
            }
        } finally {
            if (!crop.isRecycled) crop.recycle()
        }
    }

    private fun fillNormalizedCHW(pixels: IntArray, chw: FloatArray, w: Int, h: Int) {
        val plane = w * h
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = ((px shr 16) and 0xFF) / 255f
            val g = ((px shr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            chw[i] = (r - 0.5f) / 0.5f
            chw[plane + i] = (g - 0.5f) / 0.5f
            chw[2 * plane + i] = (b - 0.5f) / 0.5f
        }
    }

    companion object {
        /** Standard-Dateinamen im Modellordner (PaddlePaddle-Exporte). */
        fun fromModelDir(dir: File, threads: Int = 4): PpOcrOnnxEngine {
            fun firstExisting(names: List<String>, what: String): File =
                names.map { File(dir, it) }.firstOrNull { it.exists() }
                    ?: error("Kein $what gefunden in $dir (gesucht: $names)")
            val det = firstExisting(listOf("ppocrv5_det.onnx", "det.onnx", "inference.onnx"), "Detektionsmodell")
            val rec = firstExisting(
                listOf("ppocrv5_rec_latin.onnx", "rec.onnx", "latin_rec.onnx", "inference.onnx"),
                "Erkennungsmodell",
            )
            val yml = listOf("ppocrv5_rec_latin.yml", "inference.yml")
                .map { File(dir, it) }.firstOrNull { it.exists() }
            val dictionary = yml?.let { CtcDecoder.parseCharacterDict(it.readText()) }.orEmpty()
            require(dictionary.isNotEmpty()) {
                "Kein character_dict gefunden (inference.yml im Modellordner fehlt?)"
            }
            return PpOcrOnnxEngine(det.absolutePath, rec.absolutePath, dictionary, threads)
        }
    }
}
