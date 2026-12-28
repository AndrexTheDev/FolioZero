# FolioZero — Drittanbieter-Hinweise (THIRD_PARTY_NOTICES)

FolioZero ist selbst freie Software unter der **Apache License 2.0** (`LICENSE`).
Die folgenden Komponenten werden verwendet oder als optionale
Download-Pakete angeboten. Vollständige Lizenztexte liegen den
jeweiligen Upstream-Projekten bei; Kurzfassung in `docs/LICENSES.md`.

## Eingebettete Schriftarten (SIL OFL 1.1)
- **EB Garamond** — Copyright 2017– The EB Garamond Project Authors
  (https://github.com/octaviopardo/EBGaramond12), via `google/fonts` `ofl/ebgaramond`.
  SIL Open Font License 1.1; der vollständige OFL-Text liegt als
  `assets/fonts/OFL-EBGaramond.txt` bei und ist Teil der App.
- **Junicode** (eingebettete Datei: Junicode-Ansund-Regular, ein
  Junicode-2-Regular) — Copyright © Peter S. Baker und die Junicode
  contributors (https://github.com/psb1558/Junicode-font).
  SIL Open Font License 1.1; OFL-Text: `assets/fonts/OFL-Junicode.txt`.

## Laufzeit-/Build-Abhängigkeiten (Apache-2.0 / MIT / BSD)
- ONNX Runtime (Microsoft) — MIT. `com.microsoft.onnxruntime:onnxruntime-android`.
- Tesseract4Android (adaptech-cz) inkl. Tesseract OCR (tesseract-ocr),
  Leptonica (Dan Bloomberg / Leptonica community), libjpeg, libpng — Apache-2.0.
- OpenCV (opencv.org) — Apache-2.0. `org.opencv:opencv` (Maven Central).
- PdfiumAndroidKt (Johann Gray / io.legere), basierend auf
  PdfiumAndroid (Bartosz Schiller) und PDFium (Google, BSD-ähnliche
  Lizenz im LICENSE-Deckblatt) — Apache-2.0.
- llama.cpp (ggml-org) inkl. `libmtmd` — MIT.
- Kotlin (JetBrains) und kotlinx-coroutines — Apache-2.0.
- OkHttp (Square) — Apache-2.0 (nur optionales Server-Bridge-Modul).
- AndroidX Bibliotheken (Google) — Apache-2.0: Compose (BOM), CameraX,
  Room, Lifecycle, Navigation, Core-KTX.
- JUnit 4 — Eclipse Public License 2.0 (nur Test-Runtime, **nicht** in der APK).
  *Hinweis: EPL ist eine Test-Only-Ausnahme außerhalb der App-Whitelist —
  sie landet nie im Release-Artefakt.*

## Modelle (Download-Pakete, nicht Teil der APK)
- **PP-OCRv5 Mobile (ONNX)** — PaddlePaddle, Apache-2.0.
  Detektoren/Recognizer werden vom Nutzer geladen und sind SHA-256-geprüft.
- **Tesseract-Sprachdaten** (`tessdata_best`/`tessdata`, inkl.
  `script/Fraktur.traineddata`) — tesseract-ocr, Apache-2.0.
- **Kurrent Transcriber 1B (GGUF)** — 13fragments, **CC BY-SA 4.0**
  (Basismodell LightOnOCR-3-1B von LightOn, Apache-2.0). Wird **nicht**
  statisch ausgeliefert; Download nur mit sichtbarer Lizenzanzeige.
  Attribution: „13fragments/kurrent-transcriber-1b-GGUF, CC BY-SA 4.0,
  https://huggingface.co/13fragments/kurrent-transcriber-1b-GGUF“.
- **LightOnOCR-3-1B · Historic German Handwriting (GGUF)** — Bernhard Straub,
  **CC BY-SA 4.0** (Stand der HF-Karte, 2026-12-28). Attribution:
  „b-straub/LightOnOCR-3-1B-Historic-German-Handwriting, CC BY-SA 4.0,
  https://huggingface.co/b-straub/LightOnOCR-3-1B-Historic-German-Handwriting“;
  der zugehörige Code `b-straub/historic-htr-ocr` steht unter MIT.

## Nicht verwendete, geprüfte Alternativen
Siehe `docs/RESEARCH_LOG.md` und `docs/LICENSES.md` (Blacklist:
Calamari/GPL-3.0, NC-Modelle, MNNKit-ToS, AGPL-EPUB-Bibliothek).
