# FolioZero

Freie, **offlinefähige** Android-App für OCR und historische Handschriftenerkennung (HTR):
moderner Druck, historische Fraktur sowie ganzseitige deutsche Kurrent-/Sütterlin-Handschriften
des 18.–20. Jahrhunderts. Kein Cloud-Zwang, keine API-Keys, keine Tracker.

> **Status (28.12.2026): Phase 0 + Phase 1 abgeschlossen, Phase 2–5 als Gerüst mit
> Fixture-Engines implementiert.** Die nativen Engine-Pfade (ONNX/Tesseract/llama.cpp)
> sind vollständig als Adapter geschrieben und durch deterministische Fake-Engines
> testbar gemacht; die Verifikation auf einem physischen Gerät steht aus
> (siehe `docs/DEVICE_TEST_CHECKLIST.md`). In der Entwicklungs-Sandbox dieser
> Iteration gab es kein JDK/Android-SDK — der Build-Nachweis erfolgt über die
> GitHub-Actions-CI, nicht über lokale Behauptungen.

## Was FolioZero kann (Soll-Stand)

1. **Stufe 1 (schnell, lokal):** PP-OCRv5 Mobile als ONNX (offizielle PaddlePaddle-Exporte,
   Apache-2.0) über ONNX Runtime; optional Tesseract 5 mit `script/Fraktur` für Fraktur-Druck.
2. **Stufe 2 (ganzseitig):** llama.cpp (`libmtmd`) mit GGUF + `mmproj`, z. B.
   *Kurrent Transcriber 1B* oder *LightOnOCR-HGH* — diese Gewichte stehen unter
   **CC BY-SA 4.0** und werden deshalb **niemals** in der APK ausgeliefert, sondern nur
   per Nutzer-Download mit Lizenzdialog (SHA-256-geprüft).
3. **Editor:** Seite ↔ Transkription, diplomatisch (`ſ`) vs. normalisiert (`s`),
   Sonderzeichen-Leiste (`ſ ꝛ äöü ß [unleserlich]`), Undo/Redo, OFL-Schriften
   EB Garamond & Junicode 2, eingebettet.
4. **Exporte (reines Kotlin):** TXT, Markdown, PAGE XML (2019), ALTO (v4), hOCR,
   TEI-XML, EPUB 3 (eigener Writer) und durchsuchbares PDF (Bild + unsichtbare Textebene).

## Architektur

Gradle-Multi-Module: `:app` (Compose/Material 3), `:core-model`, `:core-storage`
(Room, SHA-256-Downloader), `:core-imaging` (CameraX, OpenCV, PdfRenderer/Pdfium),
`:engine-api`, `:engine-fast-ocr`, `:engine-vlm-htr`, `:core-export`,
`:feature-server-bridge` (optional, default aus). Details:
[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md), [`docs/RESEARCH_LOG.md`](docs/RESEARCH_LOG.md),
[`docs/LICENSES.md`](docs/LICENSES.md), [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

**Zielplattform:** natives Android, minSdk 29, targetSdk/compileSdk 35, JDK 21,
NDK r27+, Fokus `arm64-v8a`, 16-KB-Page-Size-kompatibel (Alignment jeder Native-Lib
wird auf dem Gerät geprüft — Checkliste).

## Bauen (auf einer Maschine mit JDK 21 + Android SDK 35 + NDK r27)

```bash
gradle wrapper --gradle-version 8.13     # falls gradlew fehlt
./gradlew :core-model:test :engine-api:test :core-export:test
./gradlew :core-storage:testDebugUnitTest :core-imaging:testDebugUnitTest \
          :engine-fast-ocr:testDebugUnitTest :engine-vlm-htr:testDebugUnitTest \
          :feature-server-bridge:testDebugUnitTest
./gradlew :app:assembleDebug
python3 scripts/check_licenses.py
```

Die CI (`.github/workflows/android.yml`, CPU-only Runner) macht dasselbe bei jedem Push/PR.

## Ehrliche Hinweise zur Performance

- **PP-OCRv5 Mobile (ONNX)** ist für CPU-Geräte dimensioniert (Detektor ~4,8 MB,
  Latein-Recognizer ~8 MB); die reale Geschwindigkeit hängt von Gerät und Seite ab —
  FolioZero meldet die tatsächlich gemessene Zeit in der Diagnose-Anzeige, wir erfinden
  keine Benchmarks.
- **Ganzseiten-VLMs (1B, GGUF q8 + mmproj bf16 ≈ 1,47 GB)** brauchen voraussichtlich
  mehrere Gigabyte RAM und eher Minuten als Sekunden pro Seite auf Handy-CPUs.
  Der RAM-Guard schützt vor OOM-Kills, wehrt sich aber nicht gegen langsame Geräte.
  Microbenchmarks auf dem Zielgerät folgen in Phase 4 (`docs/DEVICE_TEST_CHECKLIST.md`).
- VLM-Ausgaben sind **Entwürfe**: Namen, Daten und Zahlen immer gegen das Scanbild prüfen.

## Lizenz

Code unter **Apache-2.0** (`LICENSE`). Eingebettete Fonts: SIL OFL 1.1.
Ausgeschlossen (Blacklist): Calamari-OCR (GPL-3.0), NC-lizenzierte Modelle,
Alibaba MNNKit (eigene ToS), proprietäre SDKs. Siehe `docs/LICENSES.md`.
