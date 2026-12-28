# FolioZero — Architektur-Blueprint (Phase 0)

## Überblick
Offline-First-Android-App (Kotlin, Jetpack Compose, Material 3,
minSdk 29 / targetSdk 35, arm64-v8a-Fokus): Foto/PDF → optionale
Perspektivkorrektur → Stufe-1-OCR (PP-OCRv5 ONNX lokal, optional
Tesseract/Fraktur) oder Stufe-2-Ganzseiten-HTR (llama.cpp `libmtmd`,
GGUF+`mmproj`, nutzerinstallierte CC-BY-SA-Pakete) → Side-by-Side-Korrektur
(diplomatisch/normalisiert, Undo/Redo) → Exporte (TXT, MD, PAGE XML,
ALTO, hOCR, TEI, EPUB 3, durchsuchbares PDF).

## Module (Gradle Multi-Module)
| Modul | Typ | Inhalt | Kern-Abhängigkeiten |
|---|---|---|---|
| `:app` | Android-App (Compose) | UI, Navigation, Presets, Editor, Modell-Manager-UI, Diagnostics, DE/EN-Strings, Fonts | alle Module |
| `:core-model` | JVM (rein Kotlin) | `Document/Page/TextRegion/TextLine/TextWord`, `BoundingBox/Polygon`, `OcrEngineId`, `ModelManifest`, Normalisierung (ſ→s, Ligaturen), Layer-Versionen | — |
| `:engine-api` | JVM (rein Kotlin) | `OcrEngine`, `EngineCapabilities`, `OcrOptions`, `EngineProgress`, `OcrResult`, `FakeOcrEngine` (Fixtures) | `:core-model`, Coroutines |
| `:core-export` | JVM (rein Kotlin) | TXT/MD/PAGE/ALTO/hOCR/TEI/EPUB3-eigen/Searchable-PDF-eigen | `:core-model` |
| `:core-storage` | Android-Lib | Room (Dokumente/Seiten/Korrekturen), SAF-Import, SHA-256-verifizierter resumabler Downloader (Range) | Room, Coroutines |
| `:core-imaging` | Android-Lib | CameraX-Capture, Quad-/Homographie-Mathematik (rein), OpenCV-Vorverarbeitung, Doppelseiten-Split, `PdfPageRenderer` (PdfRenderer-Default, Pdfium optional) | CameraX, OpenCV |
| `:engine-fast-ocr` | Android-Lib | PP-OCRv5-ONNX-Adapter (ORT), reiner CTC-Decoder + DB-CC-Boxen, Tesseract-Adapter + hOCR-Parser | ONNX Runtime, Tesseract4Android (JitPack), `:engine-api` |
| `:engine-vlm-htr` | Android-Lib | `LlamaVlmEngine` (Streaming-Flow, useMmap-Fallback, RAM-Guard, Cleanup) über `LlamaNativeBridge`; `FakeVlmEngine`; Bridge→kotlinllamacpp-Geräteschritt | `:engine-api` (+ kotlinllamacpp Phase 4) |
| `:feature-server-bridge` | Android-Lib, **optional & default aus** | Client für selbstgehostete eScriptorium/Kraken- oder OpenAI-kompatible `llama-server`-Instanzen (SSE-Parser rein testbar) | OkHttp |

Rein-JVM-Module (`core-model`, `engine-api`, `core-export`) sind bewusst
Android-frei: Exporter und Decoder laufen in CI/Unit-Tests ohne Emulator
und werden hier in der Sandbox per Syntax-Check (tree-sitter) geprüft;
echte Kompilierung in CI (§6 RESEARCH_LOG).

## Datenfluss
```
CameraX/Galerie/PDF ─► core-imaging (Quad-Korrektur, Split, Grau/Kontrast)
        │  PageImageRef (app-private Datei, kein content:// in Engines)
        ▼
Engine-Auswahl (Preset) ─► engine-api.OcrEngine.recognize(): Flow<Progress>+OcrResult
        │                         ├─ fast: PP-OCRv5 ONNX / Tesseract
        │                         └─ vlm:  llama.cpp mtmd (Token-Streaming)
        ▼
core-model.OcrResult ─► core-storage (Room, Korrektur-Layer DV/NV versioniert)
        ▼
Editor (Sync-Highlight über Line/Word-IDs) ─► core-export ─► Datei via SAF/Share
```
Abbruch: jede Engine respektiert Coroutine-`CancellationException`
(VLM zusätzlich Cooperative-Stop-Flag; native Generation wird gestoppt,
Ressourcen in `finally`/`use` freigegeben).

## Engine-Entscheidungen (Kurzform, Details: RESEARCH_LOG §1–3)
- **Stufe 1 = ONNX Runtime + offizielle PP-OCRv5-Mobile-ONNX** (Apache-2.0,
  dynamische Shapes, ein Runtime-Familienpfad). LiteRT erst mit v6-Modellen
  evaluieren; NCNN verworfen (Repo ohne Lizenz). Tesseract optional daneben
  (Fraktur-Druck ist dessen Stärke).
- **Stufe 2 = llama.cpp `libmtmd`** mit gepinntem Upstream-Commit; Kotlin-
  Anbindung über eigene `LlamaNativeBridge`-Schnittstelle (Kandidat:
  kotlinllamacpp MIT, mtmd/FD/useMmap laut README vorhanden — Geräte-
  Verifikation ausstehend). CC-BY-SA-Gewichte (Kurrent Transcriber 1B,
  LightOnOCR-HGH) **nie** in der APK, nur nutzerinitiierte Downloads mit
  Lizenzdialog; SHA-256 aus offiziellen SHA256SUMS/Katalog.
- **PDF:** Default Plattform-`PdfRenderer`; PdfiumAndroidKt (Apache-2.0)
  hinter derselben Schnittstelle, sobald 16-KB-Alignment der `.so`
  nachgewiesen ist.
- **EPUB 3:** eigener Pure-Kotlin-Writer (keine überzeugende gepflegte freie
  JVM-Lib ohne Android-Kxml2-Hack bzw. Pre-Release-Status).

## Datenschutz & Offline
Keine Netzwerk-Permission-Pflicht für Kernerkennung; INTERNET wird nur
für den expliziten Modell-Download (und optional, default-aus, die
Server-Bridge) gebraucht. Nutzerdokumente verlassen das Gerät nur, wenn
der Nutzer die Bridge selbst aktiviert und einen eigenen Server einträgt.
Modelle liegen in app-privaten Verzeichnissen; SAF-Import kopiert nur
(kein persistierter Fremd-URI-Zwang).

## Status & Phasen (siehe auch docs/DEVICE_TEST_CHECKLIST.md)
- **Phase 0:** ✅ dieser Blueprint + RESEARCH_LOG + LICENSES + NOTICES.
- **Phase 1:** Projektgerüst (diese Iteration): Module, Compose-Shell,
  Theme, DE/EN-Strings, Fonts (real), Room-Schema, reine Module mit Tests.
- **Phase 2:** CameraX/Vorschaugerüst, Quad-Mathematik, OpenCV-Adapter,
  PdfRenderer, Downloader + Tests.
- **Phase 3:** PP-OCRv5-ONNX-Engine + CTC/CC-Tests, Tesseract-Adapter.
- **Phase 4:** llama.cpp-Bridge (Geräte-Schritt), Streaming/RAM-Guard.
- **Phase 5:** Editor-Feinschliff + alle Exporter (in dieser Iteration
  bereits als reine Module vorhanden und getestet).
- **Phase 6:** CI-Härtung (Workflow liegt bei), README, Abschlussbericht.
