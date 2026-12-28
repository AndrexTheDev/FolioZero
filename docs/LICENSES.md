# FolioZero — Lizenzmatrix

Whitelist (App-Kern): **Apache-2.0, MIT, BSD-2-Clause, BSD-3-Clause,
SIL OFL 1.1 (Fonts)**. Alles andere ist entweder ausgeschlossen oder ein
eigenständiges, ausdrücklich gekennzeichnetes Nutzer-Download-Paket.

## Eingebettet / als Dependency (Whitelist)

| Komponente | Was | Lizenz | Wie genutzt |
|---|---|---|---|
| PaddleOCR (Code) | Referenz/Algorithmen | Apache-2.0 | Kein Code-Copy; eigene ONNX-Pipeline |
| PP-OCRv5 Mobile ONNX (offiziell PaddlePaddle) | det + latin rec | Apache-2.0 | Optionaler Download, SHA-256-geprüft |
| ONNX Runtime Android 1.32.0 (Maven) | `onnxruntime-android` | MIT | Dependency Stufe 1 |
| Tesseract4Android 4.9.0 (JitPack) | inkl. Tesseract 5.5.1, Leptonica 1.85.0 | Apache-2.0 | Optionale Dependency Stufe 1 |
| tessdata / tessdata_best (inkl. `script/Fraktur.traineddata`) | Trainingsdaten | Apache-2.0 | Optionaler Download |
| OpenCV 4.11.0 (Maven Central) | Bildvorverarbeitung | Apache-2.0 | Dependency Imaging |
| PdfiumAndroidKt 2.0.3 (`io.legere`) | PDF-Rendering (Fremd-.so) — **16-KB-Alignment TODO Gerät** | Apache-2.0 (+ PDFium-BSD im LICENSE) | Optional hinter Schnittstelle; Default: Plattform-PdfRenderer |
| llama.cpp (`libmtmd`) | Stufe-2-Runtime, gepinnter Commit | MIT | Native Builds Phase 4 |
| kotlinllamacpp (Kandidat) | Kotlin-Anbindung Stufe 2 | MIT | Phase 4, API auf Gerät verifizieren |
| AndroidX (Compose BOM, CameraX, Room, Lifecycle, Navigation, Core) | Framework | Apache-2.0 | Dependencies |
| Kotlin + kotlinx-coroutines | Sprache/Laufzeit | Apache-2.0 | Dependencies |
| OkHttp (nur Server-Bridge) | HTTP/SSE | Apache-2.0 | Optional-Modul, default aus |
| EB Garamond Variable Font | Typografie | **SIL OFL 1.1** | Eingebettet (`res/font`) + OFL.txt |
| Junicode (Ansund-Regular aus Upstream-Repo) | Historische Glyphen (ſ, ꝛ…) | **SIL OFL 1.1** | Eingebettet (`res/font`) + OFL.txt |

## Optionale Nutzer-Downloads (NICHT in der APK) — Lizenzanzeige Pflicht

| Paket | Lizenz | Bedingung |
|---|---|---|
| `13fragments/kurrent-transcriber-1b-GGUF` (text-q8_0 + mmproj-bf16/q8_0) | **CC BY-SA 4.0** | Download nur nach sichtbarer Anzeige von Lizenz + Attribution; SHA-256 aus offiziellem SHA256SUMS im Katalog; keine statische Einbindung; Bearbeitungen (Quantisierung) unter BY-SA weitergeben |
| `b-straub LightOnOCR-3-1B-Historic-German-Handwriting` GGUF-Paar | **CC BY-SA 4.0** (lt. HF-Karte 2026-12-28; angekündigter Wechsel zu CC BY ist **noch nicht** vollzogen) | Wie oben. Basismodell LightOnOCR-3-1B: Apache-2.0 |
| Nutzer-eigene GGUF via SAF-Import | Verantwortung des Nutzers | App zeigt fremde Lizenz unbekannt an und speichert Modell nur lokal |

## Ausgeschlossen (Blacklist) — wird nicht verwendet, CI-Lizenzcheck wacht darüber

| Komponente | Grund |
|---|---|
| Calamari-OCR | GPL-3.0 (tfaip-Abhängigkeit) |
| Escriba-OCR-1B-GGUF | CC BY-NC 4.0 (NC) |
| Alibaba MNNKit | Eigene ToS (MNN-Core Apache-2.0 wäre erlaubt, wird aktuell nicht genutzt) |
| `grimmory-tools/epub4j` | AGPL-3.0 |
| `nihui/ncnn-android-ppocrv5` (Repo) | Keine LICENSE-Datei → kein Whitelist-Nachweis |
| Jede proprietäre SDK / API-Key-Pflicht / Cloud | Verboten per Auftrag |

## Trainingsdaten-Check
Verwendete Modelle: PP-OCRv5 (Apache-2.0, keine NC-Beschränkung),
Tesseract-tessdata (Apache-2.0), LightOnOCR-HGH-Finetune (CC BY-SA,
lt. Karte nur auf offen lizenzierten Quellen trainiert; **keine NC-Daten**).
Für neue Kandidaten gilt: NC-Daten ⇒ Paket gar nicht erst in den Katalog.

Maschinenlesbare Kurzform: `scripts/check_licenses.py` (CI-Schritt).
