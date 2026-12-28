# FolioZero — Recherche-Log (Phase 0)

Stichtag der Prüfung: **2026-12-28**. Methode: GitHub-API (`gh api repos/...`),
Hugging-Face-API (Modellkarten/SHA256SUMS), Maven-Central-/Maven-Listen,
offizielle Android-Doku. Alles, was hier steht, wurde an diesem Tag real
abgerufen. Werte, die ich **nicht** verifizieren konnte, sind explizit als
`TODO / UNVERIFIED` markiert — es wurden keine Versionsnummern, Hashes oder
Benchmarks erfunden.

## 1. Stufe 1 — schnelle OCR

### 1.1 PP-OCRv5 Mobile (ONNX, offiziell von PaddlePaddle)
- Modellkarten (HF-API, abgerufen 2026-12-28):
  - `PaddlePaddle/PP-OCRv5_mobile_det_onnx` — Apache-2.0, Revision
    `e6f4fa85f00e168c862bc462aebca69eef9b3d3d`, Dateien: `inference.onnx`,
    `inference.yml`; `usedStorage` 4 826 518 Byte (det).
  - `PaddlePaddle/latin_PP-OCRv5_mobile_rec_onnx` — Apache-2.0, Revision
    `89d3a50e2c27e2e7cceeab0e944c25c807d5db4f`, `usedStorage` 8 042 023 Byte
    (Latein-Recognizer — für de/en/Fraktur-Druck der passende Recognizer).
  - Universeller (CJK+EN) Recognizer: `PaddlePaddle/PP-OCRv5_mobile_rec_onnx`
    (existiert; Größe/HASH `TODO / UNVERIFIED`, vor Release des Katalogs per
    HF-API/LFS-Pointer nachziehen).
- Code: `PaddlePaddle/PaddleOCR`, Apache-2.0, neuestes Release **v3.8.0**
  (2026-12-03). 95 095 Sterne, nicht archiviert (GitHub-API).
- Referenz-Integrationen:
  - `iFleey/PPOCRv5-Android` → umbenannt in `iFleey/PPOCR-Android`, Apache-2.0,
    Release **v2.1.0** (2026-12-26). **Aber:** Standard ist inzwischen
    PP-OCR**v6** (LiteRT), v5 nur noch optionale Recognizer (Korean/Thai/
    Arabisch), Android 13+ Voraussetzung. Für FolioZero (minSdk 29) daher nur
    als Referenz für die LiteRT-Route, nicht als Direkt-Dependency.
  - `nihui/ncnn-android-ppocrv5` — **keine LICENSE-Datei im Repo**
    (GitHub-API 404). NCNN selbst ist BSD-2-Clause, aber das Repo ohne
    Lizenzdatei = **nicht als Dependency übernehmen** (Whitelist-Verstoß im
    Zweifel). Nur als algorithmische Referenz gelesen.
  - `HoVDuc/ppocrv5-onnx` — Apache-2.0, v1.1.0 (2026-06-24), Python/uv-Tooling.
    ONNX-Export-/Benchmark-Referenz, kein Android-Code.

**Entscheidung Stufe 1:** Offizielle **PaddlePaddle-ONNX-Exporte** (Apache-2.0)
+ **ONNX Runtime Android** (siehe §3). Begründung:
- Ein Runtime für det+rec, dynamische Eingabeformen üblich, kein
  Konvertierungs-Schritt (TFLite via onnx2tf wäre ein zusätzlicher,
  nicht-offizieller Zwischenschritt mit eigener Fehlerquelle).
- LiteRT-Route (iFleey) wäre schneller auf Pixel/Google-Geräten, erfordert
  aber v6-Modelle bzw. eigene Konvertierung und meldet Android 13+ —
  FolioZero-Ziel ist minSdk 29 mit CPU-Fallback auf jedem Gerät.
- NCNN-Route verworfen: Repo ohne Lizenz (s. o.), plus zweite native Runtime
  neben ORT und llama.cpp.
- APK-Größe: ONNX-Modelle werden **nicht** eingebettet, sondern per
  Modell-Manager geladen (det ≈4,8 MB + rec ≈8 MB, SHA-256-Prüfung).
 -runtime-Größe `TODO / UNVERIFIED` (AAR vermessen beim ersten Build).

### 1.2 Tesseract4Android + Fraktur
- `adaptech-cz/Tesseract4Android`: Apache-2.0, Release **4.9.0** (2025-06-11),
  JitPack-Koordinaten laut README:
  `cz.adaptech.tesseract4android:tesseract4android:4.9.0` (Standard) bzw.
  `...:tesseract4android-openmp:4.9.0` (OpenMP). Enthält Tesseract 5.5.1,
  Leptonica 1.85.0. API: `TessBaseAPI` (nicht threadsicher → Instanz pro
  Engine-Aufruf oder Synchronisation), Datenpfad muss app-privat sein mit
  Unterordner `tessdata` (Scoped Storage, API ≥29).
- Trainingsdaten: `tesseract-ocr/tessdata_best` und `tesseract-ocr/tessdata`,
  beide Apache-2.0 (GitHub-API, letzter Push 2024-03-09 = stabil, kein
  Stillstand-Problem). `script/Fraktur.traineddata` liegt in `tessdata`
  (Unterordner `script/`); für Fraktur-Druck wird der Nutzer im Modell-Manager
  `deu` bzw. `script/Fraktur` auswählen können. Exakte Dateigrößen/HASHes:
  `TODO / UNVERIFIED` (beim Befüllen des Katalogs per GitHub-API-Contents
  nachziehen).
- **Calamari-OCR bleibt ausgeschlossen** (GPL-3.0 via tfaip) — Blacklist.

## 2. Stufe 2 — Ganzseiten-HTR / VLMs

### 2.1 LightOnOCR-HGH (Bernhard Straub)
- Code: `b-straub/historic-htr-ocr`, LICENSE = MIT für Code/Web-App; im
  LICENSE-Text ausdrücklich: Modell **CC BY-SA 4.0**, Basismodell
  LightOnOCR-3-1B Apache-2.0 (© LightOn).
- HF-Modellkarte `b-straub/LightOnOCR-3-1B-Historic-German-Handwriting`:
  `license: cc-by-sa-4.0` (HF-API), Basis `lightonai/LightOnOCR-3-1B`
  (Apache-2.0). Ganzseiten-HTR für Kurrent/lateinische Hände v. a. 19. Jh.,
  Eingabe: eine Seite, nur Bild (kein Text-Prompt), längste Kante 1540 px.
  GGUF-Paar vorhanden: `text-q8_0.gguf` (639 MB) + `mmproj-bf16.gguf`
  (829 MB). **Wichtig:** Vision-Encoder in bf16, nicht f16 (f16-Overflow →
  nur `!!!!`-Ausgabe laut Karte). Validierung: CER 4,74 % auf 610 Seiten
  (vLLM, unverifizierte Herstellerangabe — wird von FolioZero **nicht** als
  eigene Benchmark-Zahl übernommen).
- Die Karte erwähnt eine „Lizenzklarstellung in Arbeit (Wechsel nach CC BY
  4.0)“ — **solange der Wechsel nicht vollzogen ist, gilt CC BY-SA 4.0.**
  Folge: nur als optionales, nutzerinitiiertes Download-Paket mit
  Lizenz-/Attributionsanzeige, **niemals statisch in der APK**.

### 2.2 kurrent-transcriber-1b-GGUF (13fragments)
- HF-API (2026-12-28): `13fragments/kurrent-transcriber-1b-GGUF`,
  Revision `5c4c1d14df017c3f2d3de792c01db807d0a1a91f`, Lizenz
  **CC BY-SA 4.0**, Architektur qwen3, Kontext 16384, Chat-Template mit
  `<|image_pad|>` vorhanden.
- Dateien: `text-q8_0.gguf` 639 445 056 Byte, `mmproj-bf16.gguf`,
  `mmproj-q8_0.gguf`, `SHA256SUMS`. **SHA-256 (aus dem offiziellen
  SHA256SUMS, abgerufen 2026-12-28):**
  - `text-q8_0.gguf` = `14c00ac4a776014e2c5bd5422765087405bfde242d4e4c81e7f43a700f497a6a`
  - `mmproj-bf16.gguf` = `71a92609dc6510f04dc87ef726f76363ac9fce9e0dcc81abee4b6cd5e1ececbc`
  - `mmproj-q8_0.gguf` = `0dc5c0685d72dfd7b3d56425ff6ed9f3e5dd7a90984e230e4189e04fb11d9f86`
  - (Das `text-q8_0.gguf` ist laut Karte unveränderte Datei aus LightOnOCR-HGH.)
- Befehlswerte lt. Karte: Bild allein, Temperatur 0, max. 4096 Tokens,
  Repetition-Penalty 1.1 über letzte 20 Tokens. llama.cpp skaliert Bilder
  auf 1540 px längste Kante. Keine eigenen Benchmarks der GGUF-Variante.
- Dieselbe CC-BY-SA-Behandlung wie 2.1.
- `kurrentpages.org`-Stand: `TODO / UNVERIFIED` in dieser Recherche nicht
  direkt abgerufen; die HF-Karte verlinkt das Hauptmodell. Vor Phase 4
  erneut prüfen.

### 2.3 Alternative freie kompakte OCR-VLMs (geprüft, verworfen/aufgeschoben)
- **Escriba-OCR-1B-GGUF** (`tardellirs/...`): **CC BY-NC 4.0** → Blacklist
  (NC). Ausgeschlossen.
- **LightOnOCR-3-1B Basis** (Apache-2.0, `lightonai/LightOnOCR-3-1B`):
  generisches OCR-VLM (Markdown/Tabellen), **kein** historisches
  Kurrent-Finetuning. Als „Eigenes Modell / GGUF“-Kompatibilitätsziel
  brauchbar, aber kein Ersatz für 2.1/2.2 im Kurrent-Preset.
- Qwen3-VL-2B-GGUF u. a.: Apache-2.0, aber ≥1,5 GB gesamt und nicht auf
  historische deutsche Handschrift spezialisiert → kein Default,
  allenfalls Nutzer-Modell via SAF-Import.
- `13fragments/doc-decision-0.8b-GGUF` (Apache-2.0): Pre-OCR-Triage
  (Leer/Drehung/Spread), kein Transkribierer → evtl. Phase 4+ Helfer,
  nicht im Kernpfad.

## 3. Android-Inference-Runtimes

| Komponente | Stand (geprüft 2026-12-28) | Lizenz | Entscheidung |
|---|---|---|---|
| `microsoft/onnxruntime`, `onnxruntime-android` | GitHub-Release v1.32.0 (2026-11-13); Maven Central führt 1.32.0 (14.11.2026) | MIT | **Stufe 1.** `com.microsoft.onnxruntime:onnxruntime-android:1.32.0`. AAR-Metadaten (min. compileSdk) `TODO / UNVERIFIED` beim ersten Sync; ggf. auf 1.31.x zurück. QNN-Variante (`onnxruntime-android-qnn`) erst nach Geräte-Test. |
| `google-ai-edge/LiteRT` | GitHub v2.5.0 (2026-12-17); Maven `com.google.ai.edge.litert:litert-api` 2.4.2 (10.12.2026) | Apache-2.0 | Beobachtet. Nicht im Kernpfad (s. §1.1). |
| `alibaba/MNN` (nur Core) | GitHub aktiv (Push 2026-12-28) | Apache-2.0 | **Nur Core erlaubt**; MNNKit ausdrücklich ausgeschlossen. Derzeit nicht benötigt. |
| `ggml-org/llama.cpp` | MIT (LICENSE geprüft), `libmtmd` seit 04/2025 in `docs/multimodal.md` dokumentiert; Releases fast täglich (b13759 am 28.12.2026) | MIT | **Stufe 2, als gepinnte Native-Builds.** Kein „latest“ im Build — fester Commit/Hash im Phase-4-Buildplan eintragen. |
| `ljcamargo/kotlinllamacpp` | MIT, README-Changelog „v0.5.3 (Latest)“; multimodal + FD-Passing, `useMmap`-Parameter seit 0.5.2, Fehler-Callbacks seit 0.5.1 | MIT | **Kandidat Stufe 2.** Koordinaten `io.github.ljcamargo:llamacpp-kotlin` (0.4.0 im README-Snippet). Version 0.5.3 `TODO / UNVERIFIED` (Maven Central beim ersten Sync prüfen), mtmd-Wiring auf Gerät verifizieren. |
| `tensai-app/llama.kt` | Apache-2.0, llama.cpp b11960 gepinnt, **mtmd vendored aber „not yet wired through the Kotlin API“** (README) | Apache-2.0 | Für Vision derzeit **nicht** geeignet; als Text-Fallback-Beobachtung. |
| `its-hazratbilal/android-ai-kit`, `zhouwg/ggml-hexagon` | MIT; Hexagon-Backend experimentell (NPU, anderes Repo) | MIT | Nicht im Kernpfad; Hexagon nur nach Stabilitätsnachweis. |
| Alibaba **MNNKit** | — | eigene ToS | **Blacklist.** |

Architektur-Folge für Stufe 2: FolioZero definiert die Schnittstelle
`LlamaNativeBridge` selbst (`engine-vlm-htr`) und bindet dahinter
`kotlinllamacpp` (oder einen eigenen JNI-Build der llama.cpp-Beispiele
`examples/llama.android`) ein. Plus: deterministische `FakeVlmEngine` für
Tests/UI ohne Dateien. Exakter Geräte-Schritt in
`docs/DEVICE_TEST_CHECKLIST.md`.

## 4. Bildverarbeitung, PDF, Export, Fonts

- **OpenCV:** `org.opencv:opencv` auf Maven Central seit 4.9.0; 4.11.0
  (2025-01-16) gelistet (Sonatype). Lizenz: Apache-2.0 (OpenCV seit 4.5).
  **Entscheidung:** Maven Central `4.11.0` statt `nihui/opencv-mobile`
  (ebenfalls Apache-2.0, Release v38, aber Binary-Fremdbezug ohne
  Versionsbindung an OpenCV-Release).
- **PDF:** `johngray1965/PdfiumAndroidKt` — LICENSE-Datei geprüft:
  Apache-2.0 (Deckblatt „Original work Copyright 2015 Bekket McClane“ +
  PDFium-BSD-Teil). Maven laut README: `io.legere:pdfiumandroid:2.0.3`
  (stabile 2.0.3; 3.0.4-alpha01 ist Alpha). 
  `oothp/PdfiumAndroid` — ebenfalls Apache-2.0 (gleiche Deckdatei), aber
  letzter Release 1.9.5-beta01 (2025-05-27) und Beta-Status.
  **16-KB-Page-Size:** In beiden Repos kein expliziter Nachweis gefunden
  (`TODO / UNVERIFIED`). FolioZero nutzt daher im Gerüst den plattform-
  eigenen `android.graphics.pdf.PdfRenderer` (API 21+, keine Native-Lib,
  automatisch 16-KB-sicher) hinter der `PdfPageRenderer`-Schnittstelle und
  aktiviert PdfiumAndroidKt erst nach `llvm-objdump/readelf`-Alignment-
  Prüfung der `.so` auf einem Gerät (Checkliste). 16-KB-Grundlage im
  Projekt: `packaging.jniLibs.useLegacyPackaging=false` (AGP-Default ≥8.5
  ist 16-KB-kompatibel ausgelegt; Alignment der Fremd-.so bleibt zu prüfen).
- **PAGE↔ALTO:** `OCR-D/page-to-alto` (Apache-2.0, Python) und
  `UB-Mannheim/ocr-fileformat` (MIT, Python) sind **Referenzen für die
  Schemata**, werden aber nicht eingebettet. FolioZero schreibt PAGE
  (2019-Namespace `…/PAGE/gts/page2019`) und ALTO (v4-Namespace) direkt in
  reinem Kotlin (`:core-export`) — vermeidet Python-Runtime und hält die
  Exporte unit-testbar.
- **hOCR/TEI:** Kein Kotlin-Ökosystem nötig; hOCR als HTML5 mit
  `ocrx_word`-Klassen, TEI als minimales `facsimile`+`text`-Gerüst,
  beide direkt in Kotlin erzeugt.
- **EPUB 3:** Kandidaten geprüft:
  - `io.documentnode:epub4j-core:4.2.1` (Apache-2.0, Fork von epublib) —
    funktional, aber epub4j braucht **kxml2-Relokation auf Android**
    (versteckte Plattform-Klasse darf nicht verwendet werden; vgl.
    Kindlify-Projektbeschreibung) und EPUB2-Zentrierung (NCX statt
    EPUB3-Navigation).
  - `com.darkrockstudios:epub4kmp-core:0.1.0` (Apache-2.0) — **Pre-Release
    (0.1.0), API im Fluss**, bringt okio/xmlutil/kmp-zip als Zusatzdeps.
  - `grimmory-tools/epub4j` — **AGPL-3.0** → Blacklist.
  **Entscheidung:** Eigener minimaler Pure-Kotlin-EPUB3-Writer in
  `:core-export` (`ZipOutputStream`, `mimetype` unkomprimiert als erster
  Eintrag, `META-INF/container.xml`, `content.opf`, `nav.xhtml`,
  Kapitel-XHTML je Seite, optionale eingebettete OFL-Font). EPUBCheck als
  Geräte-/CI-Schritt (Checkliste).
- **Schriftarten (OFL 1.1, Dateien real heruntergeladen & eingebettet):**
  - **EB Garamond** (Variable Font `EBGaramond[wght].ttf`, 851 176 Byte,
    SHA-256 `ef9512f92f6d579e…`, aus `google/fonts:ofl/ebgaramond`,
    OFL.txt mitgeliefert).
  - **Junicode 2:** Kein Verzeichnis `ofl/junicode` in `google/fonts`
    (404 geprüft). Upstream `psb1558/Junicode-font` (OFL-1.1 im LICENSE),
    aktuelle Releases v2.226 (2026-06-20). Eingebettet wird die im Repo
    liegende `Junicode-Ansund-Regular.otf` (1 001 864 Byte, SHA-256
    `075404e7bee23113…`) — ein Junicode-2-Regular mit Familienname
    „Junicode-Ansund“. Die volle Release-Zip (59 MB) ist ein
    GitHub-Release-Asset; auf dem Gerät/der Maschine mit Inet-Zugang
    nachladen und ersetzen (Checkliste). Beide Fonts: SIL OFL 1.1,
    in `THIRD_PARTY_NOTICES.md` mit Attribution.

## 5. Build-Toolchain (Zielvorgaben aus dem Auftrag)
- JDK 21, NDK r27+, `minSdk 29`, `targetSdk 35`, `compileSdk 35`, ABI-Fokus
  `arm64-v8a` (nur diese ABI im Release; x86_64 optional für Emulator).
- **AGP 8.13.2** (offizielle Release Notes: min. Gradle 8.13, JDK 17,
  Build-Tools 35.0.0, max. API 36, unterstützt Kotlin 2.3 laut Notes) +
  **Gradle 8.13** Wrapper + **Kotlin 2.2.21** `TODO / UNVERIFIED`
  (beim ersten Sync per CI verifizieren; Fallback 2.1.21) +
  **Compose BOM 2025.06.01** `TODO / UNVERIFIED` (bewusst nicht die
  allerneuesten BOMs: Compose 1.13-Linie verlangt compileSdk ≥37.1 —
  unvereinbar mit dem compileSdk-35-Ziel).
- 16-KB-Page-Size (Android 15+): AGP-seitig Standard; **jede**
  Fremd-Native-Lib (ORT, Tesseract, OpenCV, Pdfium, llama.cpp) vor
  Release per `readelf -lW | grep LOAD` (ALIGN ≥ 0x4000) prüfen —
  Checkliste, CI-Rauchtest `TODO`.

## 6. Was in dieser Umgebung NICHT ging (ehrlich)
- Kein JDK/Android-SDK in der Sandbox; GitHub-**Release-Assets**
  (`release-assets.githubusercontent.com`) aus der Sandbox nicht
  erreichbar (SSL-Fehler) → kein Gradle-`assembleDebug`, keine
  Kotlin-Kompilierung hier ausführbar. Kompilier- und Test-Nachweis
  erfolgt über die GitHub-Actions-CI (`android.yml`) plus Syntaxprüfung
  der Kotlin-Dateien per tree-sitter in der Sandbox.
- Kein physisches Android-Gerät → alle nativen Pfade (ORT, Tesseract,
  Pdfium, llama.cpp/mtmd) sind als vollständige Adapter + Fixture-/Fake-
  Engines implementiert und mit `TODO (Gerät)`-Punkten in der
  Geräte-Checkliste versehen.

## Nachtrag 2026-12-28 (später am Tag): CI-Verifikation
- Erster komplett grüner GitHub-Actions-Lauf **52370253267** (JDK 21,
  Gradle 8.13, AGP 8.13.2, Kotlin 2.2.21, Compose BOM 2025.06.01,
  Room 2.7.2/KSP 2.2.21-2.0.4, CameraX 1.4.2, Coroutines 1.10.2,
  OkHttp 4.12.0, ONNX Runtime 1.32.0 mit compileSdk 35, OpenCV 4.11.0):
  alle JVM- + Android-Unit-Tests grün, `assembleDebug` grün
  (Debug-APK 84,6 MB inkl. x86_64-Debug-ABI + aller Native-Libs).
- Fehler unterwegs behoben (jeweils mit Beleg): fehlende `compose-bom`
  im Catalog; `TessBaseAPI` liegt in `com.googlecode.tesseract.android`
  (4.9.0, `getHOCRText(int)`/`recycle()` im Java-Quelltext geprüft);
  OpenCV-Vararg-Spread; `com.sun.net.httpserver` im Android-Unit-
  Classpath nicht verfügbar → Raw-Socket-Testserver.
- Release-Build (Minify/Shrink) und automatischer 16-KB-Alignment-Check
  (`scripts/check_16kb.py`) wurden zur CI hinzugefügt.

### Nachtrag 2 (16-KB-Härtung, Lauf 52380812896 komplett grün)
- Befund: Unter NDK r27 (AGP-Bundled) war `libc++_shared.so` nur
  0x1000-aligned; unter NDK r28 stammen die 0x1000-Kopien aus AARs
  (u. a. OpenCV). Fix: NDK `28.2.13676358` gepinnt; die App stellt die
  16-KB-aligned libc++ aus dem NDK-r28-Sysroot als eigene jniLibs
  bereit (`copyAlignedLibcxxShared` in `app/build.gradle.kts`, kein
  Binary im Repo) — Projektquellen gewinnen beim Merge.
- RELRO (offizielle Regel mit drei Bedingungen inkl. „kein schreibbares
  Datum folgt“) scheiterte an vier Hersteller-Libs pre-fix:
  OpenCV 4.11.0 (16-KB-Fix ab 4.12.0, `opencv/ci-gha-workflow#246` →
  **4.13.0**), CameraX 1.4.2 (Fix Ia12ae/b/569434844 → **1.7.0**),
  `libandroidx.graphics.path.so` (BOM-Pin 1.0.1 → **graphics-path 1.1.0**
  erzwungen). Alle drei Bumps per CI-Annotations verifiziert.
- `compileSdk` 35 → **36** (targetSdk bleibt 35; AGP 8.13.2), CI
  installiert `platforms;android-36` + build-tools 36/35 paketweise
  (sdkmanager 20.0; Einzelinstall + Retry + `--update`).
- Ergebnis Lauf **52380812896**: JVM-Tests, Android-Unit-Tests, Lint,
  `assembleDebug`, `assembleRelease`, **16-KB-Check (LOAD ≥ 0x4000 +
  RELRO-Regel für jede arm64-.so in beiden APKs)**, APK-Upload — alles
  grün. Debug-APK-Artefakt: 89.882.176 Bytes.
