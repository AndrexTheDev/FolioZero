package dev.foliozero.storage

import dev.foliozero.model.ModelManifest

/**
 * Katalog der herunterladbaren Modellpakete.
 *
 * Ehrlichkeits-Regeln (Auftrag §6):
 * - URLs/Größen/Lizenzen: nur Werte aus der Recherche (2026-12-28,
 *   docs/RESEARCH_LOG.md). Nicht verifizierte SHA-256 bleiben `null`
 *   (Downloader erzwingt dann keinen Hash, UI zeigt „ungeprüft").
 * - CC-BY-SA-Pakete: `externalDownloadOnly = true` +
 *   `licenseNeedsAttributionDialog` → UI muss Lizenzdialog zeigen,
 *   bevor der Download startet. Diese Dateien werden **niemals** ins APK gepackt.
 */
object ModelCatalog {

    const val LICENSE_APACHE = "Apache-2.0"
    const val LICENSE_CC_BY_SA = "CC-BY-SA-4.0"

    private const val HF = "https://huggingface.co"

    val entries: List<ModelManifest> = listOf(
        // ---- Stufe 1: PP-OCRv5 Mobile (offizielle PaddlePaddle-ONNX, Apache-2.0)
        ModelManifest(
            id = "ppocrv5-det-mobile",
            displayName = "PP-OCRv5 Mobile — Texterkennung (Detektion)",
            license = LICENSE_APACHE,
            downloadUrl = "$HF/PaddlePaddle/PP-OCRv5_mobile_det_onnx/resolve/main/inference.onnx",
            sizeBytes = 4_826_518, // HF usedStorage der Det-Revision e6f4fa85
            sha256 = null, // TODO-VERIFY: LFS-SHA-256 beim Befüllen des Release-Katalogs nachtragen
            ramEstimateBytes = 60_000_000,
            externalDownloadOnly = false,
            purposeKey = "model_ppocr_det_purpose",
            files = listOf("inference.onnx"),
        ),
        ModelManifest(
            id = "ppocrv5-rec-latin-mobile",
            displayName = "PP-OCRv5 Mobile — Latein-Recognizer (de/en, Fraktur-Druck)",
            license = LICENSE_APACHE,
            downloadUrl = "$HF/PaddlePaddle/latin_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.onnx",
            sizeBytes = 8_042_023, // HF usedStorage der Revision 89d3a50e
            sha256 = null, // TODO-VERIFY
            ramEstimateBytes = 90_000_000,
            externalDownloadOnly = false,
            purposeKey = "model_ppocr_rec_latin_purpose",
            files = listOf("inference.onnx"),
        ),
        ModelManifest(
            id = "ppocrv5-rec-latin-dict",
            displayName = "PP-OCRv5 Latein — Zeichenvorrat (inference.yml)",
            license = LICENSE_APACHE,
            downloadUrl = "$HF/PaddlePaddle/latin_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.yml",
            sizeBytes = 0, // TODO-VERIFY exakte Bytezahl per HF-API-Siblings
            sha256 = null, // TODO-VERIFY
            ramEstimateBytes = 0,
            externalDownloadOnly = false,
            purposeKey = "model_ppocr_rec_dict_purpose",
            files = listOf("inference.yml"),
        ),
        // ---- Stufe 1 (optional): Tesseract (Apache-2.0, tessdata_best/tessdata)
        ModelManifest(
            id = "tessdata-deu-fraktur",
            displayName = "Tesseract: Deutsch + Fraktur (script/Fraktur)",
            license = LICENSE_APACHE,
            downloadUrl = "https://github.com/tesseract-ocr/tessdata/raw/main/script/Fraktur.traineddata",
            sizeBytes = 0, // TODO-VERIFY per GitHub-Contents-API (Größe live eintragen)
            sha256 = null, // TODO-VERIFY
            ramEstimateBytes = 120_000_000,
            externalDownloadOnly = false,
            purposeKey = "model_tess_fraktur_purpose",
            files = listOf("tessdata/script/Fraktur.traineddata"),
        ),
        // ---- Stufe 2: CC-BY-SA — NUR als Nutzer-Download, nie statisch in der APK.
        // SHA-256 aus dem offiziellen SHA256SUMS (abgerufen 2026-12-28).
        ModelManifest(
            id = "kurrent-transcriber-1b-gguf",
            displayName = "Kurrent Transcriber 1B (GGUF, ganzseitig)",
            license = LICENSE_CC_BY_SA,
            downloadUrl = "$HF/13fragments/kurrent-transcriber-1b-GGUF/resolve/main/text-q8_0.gguf",
            sizeBytes = 639_445_056,
            sha256 = "14c00ac4a776014e2c5bd5422765087405bfde242d4e4c81e7f43a700f497a6a",
            ramEstimateBytes = 2_200_000_000,
            externalDownloadOnly = true,
            purposeKey = "model_kurrent_purpose",
            files = listOf("text-q8_0.gguf"),
        ),
        ModelManifest(
            id = "kurrent-transcriber-1b-mmproj-bf16",
            displayName = "Kurrent Transcriber 1B — Vision-Projektor (mmproj bf16)",
            license = LICENSE_CC_BY_SA,
            downloadUrl = "$HF/13fragments/kurrent-transcriber-1b-GGUF/resolve/main/mmproj-bf16.gguf",
            sizeBytes = 829_000_000, // TODO-VERIFY exakte Bytezahl per HF-API-Siblings
            sha256 = "71a92609dc6510f04dc87ef726f76363ac9fce9e0dcc81abee4b6cd5e1ececbc",
            ramEstimateBytes = 900_000_000,
            externalDownloadOnly = true,
            purposeKey = "model_kurrent_mmproj_purpose",
            files = listOf("mmproj-bf16.gguf"),
        ),
        ModelManifest(
            id = "lightonocr-hgh-gguf",
            displayName = "LightOnOCR-HGH (GGUF-Paar, ganzseitig)",
            license = LICENSE_CC_BY_SA,
            downloadUrl = "$HF/b-straub/LightOnOCR-3-1B-Historic-German-Handwriting/resolve/main/text-q8_0.gguf",
            sizeBytes = 639_443_296, // HF-API gguf.totalFileSize (Stand 2026-12-28)
            sha256 = null, // TODO-VERIFY: kein SHA256SUMS im Repo gefunden — erst nach Abruf eintragen
            ramEstimateBytes = 2_200_000_000,
            externalDownloadOnly = true,
            purposeKey = "model_lighton_hgh_purpose",
            files = listOf("text-q8_0.gguf", "mmproj-bf16.gguf"),
        ),
    )

    fun byId(id: String): ModelManifest? = entries.firstOrNull { it.id == id }

    /** Alle Pakete, deren Download ohne Attributionsdialog laufen darf. */
    val apacheOnly: List<ModelManifest> get() = entries.filter { it.license == LICENSE_APACHE }
}
