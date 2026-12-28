package dev.foliozero.app.ui

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.foliozero.app.R
import dev.foliozero.engine.FakeOcrEngine
import dev.foliozero.engine.OcrOptions
import dev.foliozero.engine.PageImageRef
import dev.foliozero.engine.ScriptPreset
import dev.foliozero.export.EpubExporter
import dev.foliozero.export.Exporters
import dev.foliozero.export.SearchablePdfExporter
import dev.foliozero.imaging.CameraCapture
import dev.foliozero.imaging.OpenCvProcessor
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.room.Room
import dev.foliozero.storage.DocumentEntity
import dev.foliozero.storage.FolioDatabase
import dev.foliozero.storage.PageEntity
import dev.foliozero.imaging.PlatformPdfPageRenderer
import dev.foliozero.model.Document
import dev.foliozero.model.ModelManifest
import dev.foliozero.model.Normalizer
import dev.foliozero.model.TextLayer
import dev.foliozero.storage.ModelCatalog
import dev.foliozero.storage.ModelDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DecimalFormat

// ------------------------------------------------------------------ App-Shell

enum class TranscriptionFont { EB_GARAMOND, JUNICODE }

private object Routes {
    const val HOME = "home"
    const val SCAN = "scan"
    const val EDITOR = "editor"
    const val MODELS = "models"
    const val SETTINGS = "settings"
}

/**
 * Zentraler, bewusst einfacher UI-State (Phase-1-Gerüst).
 * Persistenz (Room/SAF) folgt in Phase 2 — der State hält das aktuelle
 * Dokument + Editor-Historie in-memory, Exporte laufen bereits echt.
 */
class AppUiState {
    var document: Document by mutableStateOf(
        Document(title = "Demo: Amtsbuch 1813", pages = emptyList()),
    )
    var font: TranscriptionFont by mutableStateOf(TranscriptionFont.EB_GARAMOND)
    var bridgeEnabled: Boolean by mutableStateOf(false)
    var bridgeUrl: String by mutableStateOf("http://127.0.0.1:8080/v1/")
    var preset: ScriptPreset by mutableStateOf(ScriptPreset.HISTORIC_FRAKTUR)
    var scanImagePath: String? by mutableStateOf(null)
    var lastEngineModel: String? by mutableStateOf(null)
    var lastEngineWarning: String? by mutableStateOf(null)
    var lastDurationMs: Long by mutableStateOf(0)
}

@Composable
fun rememberTranscriptionFontFamily(font: TranscriptionFont): FontFamily =
    if (font == TranscriptionFont.JUNICODE) {
        FontFamily(Font(R.font.junicode))
    } else {
        FontFamily(Font(R.font.eb_garamond))
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolioZeroApp() {
    val nav = rememberNavController()
    val state = remember { AppUiState() }
    val context = LocalContext.current
    val database = remember {
        Room.databaseBuilder(context.applicationContext, FolioDatabase::class.java, "foliozero.db")
            .fallbackToDestructiveMigration()
            .build()
    }
    // Dokument-Zustand in Room spiegeln (append-only Korrekturen separat beim Export).
    LaunchedEffect(state.document) {
        try {
            withContext(Dispatchers.IO) { persistDocument(database, state.document) }
        } catch (t: Throwable) {
            android.util.Log.w("FolioZero", "Room-Persistenz fehlgeschlagen: ${t.message}")
        }
    }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route ?: Routes.HOME

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.app_name)) })
        },
        bottomBar = {
            NavigationBar {
                BottomItem(nav, Routes.HOME, stringResource(R.string.nav_home)) { Icon(Icons.Filled.Home, null) }
                BottomItem(nav, Routes.SCAN, stringResource(R.string.nav_scan)) { Text("◎") }
                BottomItem(nav, Routes.EDITOR, stringResource(R.string.nav_editor)) { Icon(Icons.Filled.Edit, null) }
                BottomItem(nav, Routes.MODELS, stringResource(R.string.nav_models)) { Text("⬇") }
                BottomItem(nav, Routes.SETTINGS, stringResource(R.string.nav_settings)) { Icon(Icons.Filled.Settings, null) }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(padding),
        ) {
            composable(Routes.HOME) { HomeScreen(state, nav) }
            composable(Routes.SCAN) { ScanScreen(state, nav) }
            composable(Routes.EDITOR) { EditorScreen(state, database) }
            composable(Routes.MODELS) { ModelsScreen() }
            composable(Routes.SETTINGS) { SettingsScreen(state) }
        }
        // route wird nur für Debug genutzt (Bottom-Bar-State kommt aus NavController).
        LaunchedEffect(route) { /* no-op: hält den State im Composition-Graph */ }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BottomItem(
    nav: NavController,
    route: String,
    label: String,
    icon: @Composable () -> Unit,
) {
    val backStack by nav.currentBackStackEntryAsState()
    val selected = backStack?.destination?.route == route
    NavigationBarItem(
        selected = selected,
        onClick = {
            nav.navigate(route) {
                launchSingleTop = true
                restoreState = true
                popUpTo(Routes.HOME) { saveState = true }
            }
        },
        icon = icon,
        label = { Text(label) },
    )
}

// ------------------------------------------------------------------ Home

@Composable
private fun HomeScreen(state: AppUiState, nav: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.home_subtitle), style = MaterialTheme.typography.bodyMedium)
        PresetCard(state, ScriptPreset.MODERN_PRINT, R.string.preset_modern_print, R.string.preset_modern_print_desc)
        PresetCard(state, ScriptPreset.HISTORIC_FRAKTUR, R.string.preset_historic_fraktur, R.string.preset_historic_fraktur_desc)
        PresetCard(state, ScriptPreset.KURRENT_PAGE, R.string.preset_kurrent_page, R.string.preset_kurrent_page_desc)
        PresetCard(state, ScriptPreset.CUSTOM_MODEL, R.string.preset_custom_model, R.string.preset_custom_model_desc)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.home_offline_note))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { nav.navigate(Routes.SCAN) }) { Text(stringResource(R.string.action_scan_now)) }
                    OutlinedButton(onClick = {
                        scope.launch {
                            val engine = FakeOcrEngine()
                            val result = withContext(Dispatchers.Default) {
                                engine.recognize(PageImageRef("demo-fixture.jpg", 2480, 3508), OcrOptions(preset = state.preset))
                            }
                            state.document = Document(
                                title = state.document.title,
                                pages = listOf(
                                    dev.foliozero.model.Page(
                                        imagePath = state.scanImagePath,
                                        imageWidth = 2480, imageHeight = 3508,
                                        regions = result.regions,
                                        engineId = result.engineId.name,
                                    ),
                                ),
                            )
                            state.lastEngineModel = result.modelName
                            state.lastDurationMs = result.durationMs
                            nav.navigate(Routes.EDITOR)
                        }
                    }) { Text(stringResource(R.string.action_use_demo_page)) }
                }
            }
        }
        if (state.document.pages.isEmpty()) {
            Text(stringResource(R.string.home_no_document), style = MaterialTheme.typography.bodySmall)
        }
        // context nur für spätere Room-Verdrahtung referenziert (Phase 2).
        LaunchedEffect(Unit) { context.packageName }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun PresetCard(state: AppUiState, preset: ScriptPreset, titleRes: Int, descRes: Int) {
    val selected = state.preset == preset
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(descRes), style = MaterialTheme.typography.bodySmall)
            }
            FilterChip(
                selected = selected,
                onClick = { state.preset = preset },
                label = { Text(if (selected) "✓" else "•") },
            )
        }
    }
}

// ------------------------------------------------------------------ Scan

@Composable
private fun ScanScreen(state: AppUiState, nav: NavController) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
    }
    LaunchedEffect(Unit) { if (!hasPermission) launcher.launch(Manifest.permission.CAMERA) }

    // SAF-PDF-Import: Datei in den App-Bereich kopieren, Seite 1 per
    // PdfRenderer als Bitmap rendern, dann wie einen Scan weitergeben.
    val pdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val rendered = withContext(Dispatchers.IO) {
                        val dir = File(context.cacheDir, "pdf-import").apply { mkdirs() }
                        val copy = File(dir, "import-" + System.currentTimeMillis() + ".pdf")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            copy.outputStream().use { out -> input.copyTo(out) }
                        } ?: error("PDF konnte nicht gelesen werden")
                        val page = PlatformPdfPageRenderer().renderPage(copy, 0, 2000)
                        val scansDir = File(context.filesDir, "scans").apply { mkdirs() }
                        val img = File(scansDir, "pdfseite-" + System.currentTimeMillis() + ".jpg")
                        img.outputStream().use { out ->
                            page.bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
                        }
                        Triple(img, page.bitmap.width, page.bitmap.height)
                    }
                    state.scanImagePath = rendered.first.absolutePath
                    val choice = EngineFactory.create(
                        context, state.preset,
                        OcrOptions(preset = state.preset),
                    )
                    state.lastEngineWarning = choice.note
                    val result = withContext(Dispatchers.Default) {
                        choice.engine.recognize(
                            PageImageRef(rendered.first.absolutePath, rendered.second, rendered.third),
                            choice.effectiveOptions,
                        )
                    }
                    state.document = Document(
                        title = "PDF-Import",
                        pages = listOf(
                            dev.foliozero.model.Page(
                                imagePath = rendered.first.absolutePath,
                                imageWidth = rendered.second, imageHeight = rendered.third,
                                regions = result.regions, engineId = result.engineId.name,
                            ),
                        ),
                    )
                    state.lastEngineModel = result.modelName
                    state.lastDurationMs = result.durationMs
                    nav.navigate(Routes.EDITOR)
                } catch (t: Throwable) {
                    Toast.makeText(context, "PDF-Import fehlgeschlagen: ${t.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val previewView = remember { PreviewView(context) }
    val cameraCapture = remember { CameraCapture(context, lifecycleOwner) }
    DisposableEffect(hasPermission) {
        if (hasPermission) cameraCapture.bind(previewView)
        onDispose { cameraCapture.release() }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.scan_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.scan_hint), style = MaterialTheme.typography.bodySmall)
        if (hasPermission) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().height(420.dp))
        } else {
            Card(Modifier.fillMaxWidth()) { Text(stringResource(R.string.scan_camera_unavailable), Modifier.padding(12.dp)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = hasPermission,
                onClick = {
                    scope.launch {
                        val captured = cameraCapture.takePicture()
                        // Dokumentenquad suchen und entzerren (OpenCV, fehlertolerant).
                        val bitmap = try {
                            val quad = OpenCvProcessor.findDocumentQuad(captured)
                            if (quad != null) OpenCvProcessor.warpPerspective(captured, quad) else captured
                        } catch (t: Throwable) {
                            captured
                        }
                        val dir = File(context.filesDir, "scans").apply { mkdirs() }
                        val file = cameraCapture.saveBitmapToPrivateFile(bitmap, dir)
                        state.scanImagePath = file.absolutePath
                        val choice = EngineFactory.create(
                            context, state.preset,
                            OcrOptions(preset = state.preset),
                        )
                        state.lastEngineWarning = choice.note
                        val result = withContext(Dispatchers.Default) {
                            choice.engine.recognize(PageImageRef(file.absolutePath, bitmap.width, bitmap.height), choice.effectiveOptions)
                        }
                        state.document = Document(
                            title = "Scan ${java.time.LocalDateTime.now()}",
                            pages = listOf(
                                dev.foliozero.model.Page(
                                    imagePath = file.absolutePath,
                                    imageWidth = bitmap.width, imageHeight = bitmap.height,
                                    regions = result.regions, engineId = result.engineId.name,
                                ),
                            ),
                        )
                        state.lastEngineModel = result.modelName
                        state.lastDurationMs = result.durationMs
                        nav.navigate(Routes.EDITOR)
                    }
                },
            ) { Text(stringResource(R.string.scan_capture)) }
            OutlinedButton(onClick = { pdfLauncher.launch(arrayOf("application/pdf")) }) {
                Text(stringResource(R.string.scan_pick_pdf))
            }
        }
    }
}

// ------------------------------------------------------------------ Editor

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun EditorScreen(state: AppUiState, database: FolioDatabase) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fontFamily = rememberTranscriptionFontFamily(state.font)
    var layer by remember { mutableStateOf(TextLayer.DIPLOMATIC) }

    val page = state.document.pages.firstOrNull()
    val engineText = page?.textOf(TextLayer.DIPLOMATIC) ?: ""
    var field by remember(page?.id, engineText) { mutableStateOf(TextFieldValue(engineText)) }
    val undoStack = remember(page?.id) { mutableStateListOf<TextFieldValue>() }
    val redoStack = remember(page?.id) { mutableStateListOf<TextFieldValue>() }

    fun pushUndo(next: TextFieldValue) {
        undoStack.add(field)
        redoStack.clear()
        field = next
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.editor_title), style = MaterialTheme.typography.titleMedium)
        if (state.lastEngineModel != null) {
            Text(
                "Modell: ${state.lastEngineModel} · ${state.lastDurationMs} ms",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(stringResource(R.string.editor_vlm_warning), style = MaterialTheme.typography.bodySmall)
            state.lastEngineWarning?.let { warning ->
                Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = layer == TextLayer.DIPLOMATIC,
                onClick = {
                    if (layer != TextLayer.DIPLOMATIC) {
                        pushUndo(field)
                        layer = TextLayer.DIPLOMATIC
                        field = TextFieldValue(engineText, selection = androidx.compose.ui.text.TextRange(engineText.length))
                    }
                },
                label = { Text(stringResource(R.string.editor_layer_diplomatic)) },
            )
            FilterChip(
                selected = layer == TextLayer.NORMALIZED,
                onClick = {
                    if (layer != TextLayer.NORMALIZED) {
                        pushUndo(field)
                        val normalized = Normalizer.normalize(field.text)
                        field = TextFieldValue(normalized, selection = androidx.compose.ui.text.TextRange(normalized.length))
                        layer = TextLayer.NORMALIZED
                    }
                },
                label = { Text(stringResource(R.string.editor_layer_normalized)) },
            )
        }
        // Original (oben) + Text (unten) — Side-by-Side auf Querformat folgt
        // über denselben State (Phase 5); hier vertikal als Editor-Gerüst.
        val bitmap = remember(state.scanImagePath) {
            state.scanImagePath?.let { BitmapFactory.decodeFile(it) }
        }
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = stringResource(R.string.editor_original),
                modifier = Modifier.fillMaxWidth().height(220.dp),
            )
        } else {
            Text(stringResource(R.string.editor_no_image), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
            value = field,
            onValueChange = { next ->
                if (next.text != field.text) {
                    undoStack.add(field)
                    if (undoStack.size > 100) undoStack.removeAt(0)
                    redoStack.clear()
                }
                field = next
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
            label = { Text(stringResource(R.string.editor_text)) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = fontFamily),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("ſ", "ꝛ", "ä", "ö", "ü", "Ä", "Ö", "Ü", "ß").forEach { ch ->
                AssistChip(
                    onClick = {
                        val sel = field.selection
                        val inserted = field.text.substring(0, sel.start) + ch + field.text.substring(sel.end)
                        pushUndo(TextFieldValue(inserted, selection = androidx.compose.ui.text.TextRange(sel.start + ch.length)))
                    },
                    label = { Text(ch) },
                )
            }
            AssistChip(
                onClick = {
                    val marker = "[unleserlich]"
                    val sel = field.selection
                    val inserted = field.text.substring(0, sel.start) + marker + field.text.substring(sel.end)
                    pushUndo(TextFieldValue(inserted, selection = androidx.compose.ui.text.TextRange(sel.start + marker.length)))
                },
                label = { Text(stringResource(R.string.editor_insert_illegible)) },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = undoStack.isNotEmpty(),
                onClick = {
                    val prev = undoStack.removeAt(undoStack.lastIndex)
                    redoStack.add(field)
                    field = prev
                },
            ) { Text(stringResource(R.string.editor_undo)) }
            OutlinedButton(
                enabled = redoStack.isNotEmpty(),
                onClick = {
                    val next = redoStack.removeAt(redoStack.lastIndex)
                    undoStack.add(field)
                    field = next
                },
            ) { Text(stringResource(R.string.editor_redo)) }
            Button(onClick = { scope.launch { exportCurrent(context, state, field.text, layer, database) } }) {
                Text(stringResource(R.string.editor_export))
            }
        }
    }
}

private suspend fun exportCurrent(context: Context, state: AppUiState, editedText: String, layer: TextLayer, db: FolioDatabase) {
    withContext(Dispatchers.IO) {
        // Editor-Text als Korrektur der ersten Seite übernehmen.
        val base = state.document
        val page = base.pages.firstOrNull()
        val effective = if (page != null) {
            base.copy(
                pages = listOf(
                    page.copy(
                        corrections = page.corrections + (layer to listOf(editedText)),
                    ),
                ) + base.pages.drop(1),
            )
        } else base
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stem = Exporters.suggestedFileName(effective, "").removeSuffix(".")
        val exports: List<Pair<String, ByteArray>> = listOf(
            "$stem.txt" to Exporters.toText(effective, layer).toByteArray(Charsets.UTF_8),
            "$stem.md" to Exporters.toMarkdown(effective, layer).toByteArray(Charsets.UTF_8),
            "$stem.page.xml" to Exporters.toPageXml(effective, 0, layer).toByteArray(Charsets.UTF_8),
            "$stem.alto.xml" to Exporters.toAltoXml(effective, 0, layer).toByteArray(Charsets.UTF_8),
            "$stem.hocr.html" to Exporters.toHocR(effective, 0, layer).toByteArray(Charsets.UTF_8),
            "$stem.tei.xml" to Exporters.toTeiXml(effective, layer).toByteArray(Charsets.UTF_8),
            "$stem.epub" to EpubExporter.export(effective, layer),
            "$stem.pdf" to SearchablePdfExporter.export(effective, layer),
        )
        val first = exports.first()
        exports.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
        // Korrektur als neue Layer-Version in Room anhängen (append-only).
        try {
            page?.let {
                db.dao().appendCorrection(
                    it.id, layer.name, editedText, System.currentTimeMillis(),
                )
            }
        } catch (t: Throwable) {
            android.util.Log.w("FolioZero", "Korrektur-Persistenz: ${t.message}")
        }
        withContext(Dispatchers.Main) {
            Toast.makeText(
                context,
                context.getString(R.string.editor_export_done, first.first),
                Toast.LENGTH_LONG,
            ).show()
            // Share-Sheet für die erste Exportdatei (TXT) anbieten.
            try {
                val uri = FileProvider.getUriForFile(
                    context, context.packageName + ".provider", File(dir, first.first),
                )
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(send, "Export teilen"))
            } catch (t: Throwable) {
                android.util.Log.w("FolioZero", "Share nicht verfügbar: ${t.message}")
            }
        }
    }
}

// ------------------------------------------------------------------ Models

@Composable
private fun ModelsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingLicense by remember { mutableStateOf<ModelManifest?>(null) }
    val progress = remember { MutableStateFlow<Map<String, Float>>(emptyMap()) }
    val jobs = remember { mutableMapOf<String, Job>() }
    var tick by remember { mutableStateOf(0) }

    fun startDownload(manifest: ModelManifest) {
        val job = scope.launch(Dispatchers.IO) {
            val dir = File(context.filesDir, "models/${manifest.id}").apply { mkdirs() }
            manifest.files.forEachIndexed { index, fileName ->
                // URL der Datei: Basisverzeichnis der Katalog-URL + Dateiname
                // (HF-Resolve-Pfade liegen im selben Repo-Verzeichnis).
                val url = manifest.downloadUrl.substringBeforeLast('/') + "/" + fileName
                val target = File(dir, fileName)
                val primaryFile = manifest.downloadUrl.substringAfterLast('/')
                val expected = if (fileName == primaryFile) manifest.sha256 else null
                ModelDownloader().download(
                    url = url,
                    destination = target,
                    expectedSha256 = expected,
                    onProgress = { written, total ->
                        val fraction = if (total > 0) written.toFloat() / total else -1f
                        progress.value = progress.value + (manifest.id to fraction)
                    },
                )
                @Suppress("UNUSED_EXPRESSION") index
            }
            withContext(Dispatchers.Main) {
                progress.value = progress.value - manifest.id
                tick++
                Toast.makeText(context, "${manifest.displayName}: fertig.", Toast.LENGTH_SHORT).show()
            }
        }
        jobs[manifest.id] = job
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(stringResource(R.string.models_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.models_subtitle), style = MaterialTheme.typography.bodySmall)
        }
        items(ModelCatalog.entries, key = { it.id }) { manifest ->
            val fraction = progress.value[manifest.id]
            val installed = remember(manifest.id, tick) {
                manifest.files.all { File(File(context.filesDir, "models/${manifest.id}"), it).exists() }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(manifest.displayName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        AssistChip(onClick = {}, label = { Text(manifest.license) })
                    }
                    Text(
                        stringResource(manifestPurposeRes(manifest.purposeKey)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.models_size_mb, manifest.sizeBytes / 1_000_000.0))
                        if (manifest.ramEstimateBytes > 0) {
                            Text(stringResource(R.string.models_ram_hint, formatBytes(manifest.ramEstimateBytes)))
                        }
                        if (manifest.sha256 != null) Text("SHA-256 ✓") else Text("SHA-256: TODO")
                    }
                    if (fraction != null) {
                        Text(
                            stringResource(R.string.models_downloading, if (fraction >= 0) "${(fraction * 100).toInt()} %" else "…"),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (installed) {
                            Text(stringResource(R.string.models_installed))
                            TextButton(onClick = {
                                File(context.filesDir, "models/${manifest.id}").deleteRecursively()
                                tick++
                            }) { Text(stringResource(R.string.models_delete)) }
                        } else {
                            Button(onClick = {
                                if (manifest.licenseNeedsAttributionDialog) pendingLicense = manifest
                                else startDownload(manifest)
                            }) { Text(stringResource(R.string.models_download)) }
                        }
                        if (fraction != null) {
                            TextButton(onClick = { jobs[manifest.id]?.cancel() }) {
                                Text(stringResource(R.string.models_cancel))
                            }
                        }
                    }
                }
            }
        }
    }

    pendingLicense?.let { manifest ->
        AlertDialog(
            onDismissRequest = { pendingLicense = null },
            title = { Text(stringResource(R.string.models_license_dialog_title)) },
            text = { Text(stringResource(R.string.models_license_dialog_body) + "\n\n" + manifest.displayName + " · " + manifest.license) },
            confirmButton = {
                TextButton(onClick = {
                    pendingLicense = null
                    startDownload(manifest)
                }) { Text(stringResource(R.string.models_license_accept)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingLicense = null }) { Text(stringResource(R.string.models_cancel)) }
            },
        )
    }
}

private fun manifestPurposeRes(key: String): Int = when (key) {
    "model_ppocr_det_purpose" -> R.string.model_ppocr_det_purpose
    "model_ppocr_rec_latin_purpose" -> R.string.model_ppocr_rec_latin_purpose
    "model_tess_fraktur_purpose" -> R.string.model_tess_fraktur_purpose
    "model_kurrent_purpose" -> R.string.model_kurrent_purpose
    "model_kurrent_mmproj_purpose" -> R.string.model_kurrent_mmproj_purpose
    "model_lighton_hgh_purpose" -> R.string.model_lighton_hgh_purpose
    else -> R.string.model_ppocr_det_purpose
}

internal fun formatBytes(bytes: Long): String {
    val units = listOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    return DecimalFormat("0.#").format(value) + " " + units[unit]
}

// ------------------------------------------------------------------ Settings

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun SettingsScreen(state: AppUiState) {
    val context = LocalContext.current
    val totalRam = remember {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        formatBytes(info.totalMem)
    }
    var heapText by remember { mutableStateOf("…") }
    LaunchedEffect(Unit) {
        heapText = formatBytes(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory())
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.settings_font_title), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.font == TranscriptionFont.EB_GARAMOND,
                onClick = { state.font = TranscriptionFont.EB_GARAMOND },
                label = { Text(stringResource(R.string.settings_font_garamond)) },
            )
            FilterChip(
                selected = state.font == TranscriptionFont.JUNICODE,
                onClick = { state.font = TranscriptionFont.JUNICODE },
                label = { Text(stringResource(R.string.settings_font_junicode)) },
            )
        }
        Text(stringResource(R.string.settings_language_note), style = MaterialTheme.typography.bodySmall)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_bridge_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.settings_bridge_desc), style = MaterialTheme.typography.bodySmall)
                Row {
                    Text(stringResource(R.string.settings_bridge_enable), Modifier.weight(1f))
                    Switch(checked = state.bridgeEnabled, onCheckedChange = { state.bridgeEnabled = it })
                }
                OutlinedTextField(
                    value = state.bridgeUrl,
                    onValueChange = { state.bridgeUrl = it },
                    label = { Text(stringResource(R.string.settings_bridge_url)) },
                    enabled = state.bridgeEnabled,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.settings_diagnostics_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.settings_diag_runtime, totalRam, heapText))
                Text(stringResource(R.string.settings_diag_engines))
                if (state.lastEngineModel != null) {
                    Text("Letzte Erkennung: ${state.lastEngineModel} · ${state.lastDurationMs} ms")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.settings_licenses_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.settings_licenses_body), style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.bodySmall)
    }
}


/** Spiegelt das In-Memory-Dokument nach Room (grobes, sicheres Upsert). */
private suspend fun persistDocument(db: FolioDatabase, document: Document) {
    val now = System.currentTimeMillis()
    db.dao().insertDocument(
        DocumentEntity(
            id = document.id,
            title = document.title,
            createdAtMillis = document.createdAt.toEpochMilli(),
            updatedAtMillis = now,
        ),
    )
    db.dao().deletePagesOf(document.id)
    db.dao().insertPages(
        document.pages.mapIndexed { index, page ->
            PageEntity(
                id = page.id,
                documentId = document.id,
                position = index,
                imagePath = page.imagePath,
                imageWidth = page.imageWidth,
                imageHeight = page.imageHeight,
                resultJson = null, // JSON-Serialisierung folgt mit dem Editor-Ausbau (Phase 5)
                engineId = page.engineId,
            )
        },
    )
}
