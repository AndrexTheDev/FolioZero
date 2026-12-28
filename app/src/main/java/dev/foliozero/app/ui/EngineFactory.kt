package dev.foliozero.app.ui

import android.content.Context
import dev.foliozero.engine.FakeOcrEngine
import dev.foliozero.engine.OcrEngine
import dev.foliozero.engine.OcrOptions
import dev.foliozero.engine.ScriptPreset
import dev.foliozero.fastocr.CtcDecoder
import dev.foliozero.fastocr.PpOcrOnnxEngine
import dev.foliozero.fastocr.TesseractEngine
import dev.foliozero.vlm.FakeVlmEngine
import java.io.File

/**
 * Wählt die Engine zum Preset — echte Modelle, wenn installiert, sonst
 * deterministische Fixture (mit Warnhinweis in der UI).
 *
 * Installationsorte (Modelle-Manager):
 * - PP-OCRv5: `filesDir/models/ppocrv5-det-mobile/inference.onnx`,
 *   `filesDir/models/ppocrv5-rec-latin-mobile/inference.onnx` +
 *   `filesDir/models/ppocrv5-rec-latin-dict/inference.yml`
 * - Tesseract: `filesDir/models/tessdata-deu-fraktur/tessdata/script/Fraktur.traineddata`
 * - VLM: GGUF-Paare unter `filesDir/models/<id>/` — die Native-Bridge
 *   (llama.cpp) folgt in Phase 4 (docs/DEVICE_TEST_CHECKLIST.md V1–V6);
 *   bis dahin Fixture-VLM mit Warnhinweis.
 */
object EngineFactory {

    data class Choice(
        val engine: OcrEngine,
        val isFixture: Boolean,
        val note: String?,
        val effectiveOptions: OcrOptions,
    )

    fun create(context: Context, preset: ScriptPreset, options: OcrOptions): Choice {
        val models = File(context.filesDir, "models")
        return when (preset) {
            ScriptPreset.MODERN_PRINT, ScriptPreset.HISTORIC_FRAKTUR -> {
                ppOcrChoice(models, options)
                    ?: tesseractChoice(context, models, preset, options)
                    ?: Choice(
                        FakeOcrEngine(),
                        isFixture = true,
                        note = "Kein OCR-Modell installiert — Fixture-Engine (Modelle-Tab öffnen).",
                        effectiveOptions = options,
                    )
            }
            ScriptPreset.KURRENT_PAGE, ScriptPreset.CUSTOM_MODEL -> {
                val gguf = findGgufPair(models)
                if (gguf != null) {
                    // Phase 4: hier LlamaVlmEngine(bridge…) statt Fixture.
                    Choice(
                        FakeVlmEngine(),
                        isFixture = true,
                        note = "GGUF gefunden (${gguf.second.name}), Native-Bridge (llama.cpp) folgt in Phase 4 — Fixture-VLM läuft.",
                        effectiveOptions = options,
                    )
                } else {
                    Choice(
                        FakeVlmEngine(),
                        isFixture = true,
                        note = "Kein GGUF-Paar installiert — Fixture-VLM (Modelle-Tab: Kurrent Transcriber laden).",
                        effectiveOptions = options,
                    )
                }
            }
        }
    }

    private fun ppOcrChoice(models: File, options: OcrOptions): Choice? {
        val det = File(models, "ppocrv5-det-mobile/inference.onnx")
        val rec = File(models, "ppocrv5-rec-latin-mobile/inference.onnx")
        val dictFile = File(models, "ppocrv5-rec-latin-dict/inference.yml")
        if (!det.exists() || !rec.exists() || !dictFile.exists()) return null
        val dictionary = CtcDecoder.parseCharacterDict(dictFile.readText())
        if (dictionary.size < 2) return null
        return Choice(
            PpOcrOnnxEngine(det.absolutePath, rec.absolutePath, dictionary),
            isFixture = false,
            note = null,
            effectiveOptions = options,
        )
    }

    private fun tesseractChoice(
        context: Context,
        models: File,
        preset: ScriptPreset,
        options: OcrOptions,
    ): Choice? {
        val tessDir = File(models, "tessdata-deu-fraktur")
        val fraktur = File(tessDir, "tessdata/script/Fraktur.traineddata")
        if (!fraktur.exists()) return null
        // TessBaseAPI-datapath = Elternverzeichnis von tessdata/.
        val opts = if (preset == ScriptPreset.HISTORIC_FRAKTUR) {
            options.copy(languages = listOf("script/Fraktur"))
        } else options
        return Choice(
            TesseractEngine(tessDataPath = tessDir.absolutePath),
            isFixture = false,
            note = null,
            effectiveOptions = opts,
        )
    }

    private fun findGgufPair(models: File): Pair<File, File>? {
        if (!models.exists()) return null
        val textModels = models.walkTopDown()
            .filter { it.isFile && it.name == "text-q8_0.gguf" }
            .toList()
        for (text in textModels) {
            val proj = text.parentFile?.listFiles()?.firstOrNull { it.name.startsWith("mmproj") }
            if (proj != null) return text to proj
        }
        return null
    }

    @Suppress("unused")
    private fun unusedContextRef(context: Context): String = context.packageName
}
