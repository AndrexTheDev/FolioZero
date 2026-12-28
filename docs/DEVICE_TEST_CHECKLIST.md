# FolioZero — Geräte-Checkliste (physisches Android-Gerät / Emulator)

Alles hier braucht eine Umgebung mit JDK 21 + Android SDK (in der
Sandbox-Iteration nicht verfügbar). Abarbeiten der Reihe nach, Ergebnisse
in `docs/RESEARCH_LOG.md` (Folgeabschnitt) nachtragen.

## D0. Erster Build
- [ ] `gradle wrapper --gradle-version 8.13` (falls `gradlew` fehlt), dann
      `./gradlew :app:assembleDebug`. Fehler aus Version-Catalog
      (`TODO-VERIFY`-Einträge) hier fixen: Kotlin/Compose-BOM/Room/CameraX/
      okHttp/Coroutines auf die tatsächlich verfügbaren Versionen ziehen.
- [ ] ONNX-Runtime-AAR (1.32.0) auf min-compileSdk prüfen; falls ≥36 gefordert:
      auf die letzte 35-kompatible Version zurück (Maven Central prüfen).
- [ ] APK installieren, App startet, DE/EN per Systemsprache umschalten.

## D1. 16-KB-Page-Size (Android 15+)
Für jede native Lib in der APK (ORT, Tesseract, OpenCV, Pdfium, llama):
```bash
unzip -p app-debug.apk lib/arm64-v8a/libonnxruntime.so > /tmp/lib.so
readelf -lW /tmp/lib.so | grep LOAD   # jede ALIGN-Spalte muss >= 0x4000 zeigen
```
- [ ] Alle `.so` bestehen den Check, oder betroffene Lib ersetzen/
      neu bauen (llama.cpp mit `-DANDROID_PLATFORM=android-29` + 16-KB-NDK-Flags).

## D2. PP-OCRv5 (Stufe 1)
- [ ] Modelle per Modell-Manager laden (det + latin rec); SHA-256 der
      Dateien ermitteln und in `ModelCatalog` eintragen (bislang `null`).
- [ ] `PpOcrOnnxEngine`: Input-Name, Normalisierung und Ausgabeshape gegen
      die `inference.yml`-Werte des geladenen Pakets verifizieren;
      DB-Postprocess ggf. ersetzen (`DetectionBoxes`-TODO).
- [ ] Testseite modernen Drucks + Frakturseite: CER von Hand stichproben,
      Boxen im Editor prüfen, Zeit pro Seite notieren (keine Benchmarks ohne Messung!).

## D3. Tesseract
- [ ] `TessBaseAPI.getHOCRText(0)`-Signatur der 4.9.0-AAR verifizieren
      (falls abweichend: Adapter anpassen, HocrParser bleibt).
- [ ] `script/Fraktur`-Sprachname auf Gerät testen; tessdata-Pfade unter
      `filesDir/tesseract/tessdata/...` korrekt installieren (Model-Manager).

## D4. OpenCV/Pdfium
- [ ] OpenCV-Init (`OpenCVLoader.initLocal()`) beim App-Start; Quad-Findung
      + Warp an 3 echten Fotos prüfen.
- [ ] PdfiumAndroidKt 2.0.3: Alignment (D1) + API-Verdrahtung gegen
      `PlatformPdfPageRenderer` tauschen, sobald bestanden.

## V. llama.cpp / libmtmd (Stufe 2)
- [ ] V1: kotlinllamacpp-Artefakt (`io.github.ljcamargo:llamacpp-kotlin`)
      auf Maven Central verifizieren (Version, ABIs). Alternativ eigenen
      JNI-Build aus `llama.cpp/examples/llama.android` (gepinnter Commit
      b13759 oder neuer, in RESEARCH_LOG festhalten).
- [ ] V2: `LlamaNativeBridge` implementieren: load (FD-Pfad), Fallback
      `useMmap=true`, generate mit leerem Prompt (Bild allein),
      temperature 0, rep-penalty 1.1/20, max 4096 Tokens.
- [ ] V3: Kurrent-GGUF-Paar laden (Lizenzdialog!), Telefon mit ≥6 GB RAM,
      1 Seite, Zeit+RAM messen; `RamGuard`-Bytes/Token an Messung anpassen.
- [ ] V4: Abbruch während Generierung (Stop-Button) — kein Leak (prüfen via
      `dumpsys meminfo dev.foliozero.app` vor/nach 5 Läufen).
- [ ] V5: Doppelseite **nicht** als ein Bild füttern (bekannte Auslassung);
      Split-Flow aus Phase 2 nutzen.
- [ ] V6: Eigene GGUF via SAF importieren (CUSTOM_MODEL-Preset).

## E. Exporte
- [ ] Mit EPUBCheck (CI/Gerät) die exportierte EPUB prüfen (Ziel: 0 Fehler).
- [ ] Durchsuchbares PDF in zwei Readern öffnen: Textsuche nach „ſiefigen"
      muss über ToUnicode finden; sichtbare Seite = Scan.
- [ ] PAGE/ALTO gegen offizielle XSDs validieren (Schemata von
      primaresearch.org / loc.gov laden, nicht einchecken).

## S. Server-Bridge
- [ ] Gegen lokalen `llama-server` (OpenAI-API) testen; Standard bleibt aus.
