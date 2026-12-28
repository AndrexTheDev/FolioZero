package dev.foliozero.bridge

import dev.foliozero.engine.EngineCapabilities
import dev.foliozero.engine.EngineProgress
import dev.foliozero.engine.OcrEngine
import dev.foliozero.engine.OcrOptions
import dev.foliozero.engine.OcrResult
import dev.foliozero.engine.PageImageRef
import dev.foliozero.engine.ProgressBus
import dev.foliozero.model.OcrEngineId
import dev.foliozero.model.TextLine
import dev.foliozero.model.TextRegion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * OPTIONALES Modul (Auftrag §3): Client für selbstgehostete
 * eScriptorium/Kraken- oder OpenAI-kompatible `llama-server`-Instanzen.
 *
 * Datenschutz: **Standardmäßig deaktiviert.** Die App funktioniert zu
 * 100 % offline ohne dieses Modul. Aktivierung nur über die Einstellungen
 * mit expliziter Server-URL des Nutzers. Es werden ausschließlich Bilder
 * an den *vom Nutzer konfigurierten* Server gesendet — nie an FolioZero.
 */
class ServerBridgeSettings {
    @Volatile var enabled: Boolean = false
    @Volatile var baseUrl: String = "http://127.0.0.1:8080/v1/"
    @Volatile var modelName: String = ""
    @Volatile var apiKey: String? = null
}

/** Reiner SSE-Parser: extrahiert Delta-Content aus OpenAI-Streaming-Chunks. */
object SseParser {
    /**
     * @return Text-Fragmente aus einem kompletten SSE-Block
     *         (mehrere `data:`-Zeilen möglich). `[DONE]` wird als [DONE] markiert.
     *         Bewusst ohne JSON-Library: `content`-Feld per Regex + JSON-Unescape,
     *         damit der Parser in reinen JVM-Unit-Tests läuft (kein org.json-Stub).
     */
    fun parseBlock(block: String): List<String> {
        val out = mutableListOf<String>()
        for (rawLine in block.lines()) {
            val line = rawLine.trim()
            if (!line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            if (payload == "[DONE]") {
                out.add(DONE)
                continue
            }
            val content = extractDeltaContent(payload)
            if (content != null) out.add(content)
        }
        return out
    }

    const val DONE = "\u0000DONE"

    private val contentRegex = Regex("\"content\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
    private val contentNullRegex = Regex("\"content\"\\s*:\\s*null")

    private fun extractDeltaContent(payload: String): String? {
        if (contentNullRegex.containsMatchIn(payload) && !contentRegex.containsMatchIn(payload)) return null
        val value = contentRegex.find(payload)?.groupValues?.get(1) ?: return null
        return unescapeJsonString(value)
    }

    fun unescapeJsonString(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    '"' -> append('"')
                    '\\' -> append('\\')
                    '/' -> append('/')
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    'b' -> append('\b')
                    'f' -> append('\u000C')
                    'u' -> {
                        val hex = s.substring(i + 2, minOf(i + 6, s.length))
                        val cp = hex.toIntOrNull(16)
                        if (cp != null) append(cp.toChar())
                        i += 4
                    }
                    else -> append(n)
                }
                i += 2
            } else {
                append(c)
                i++
            }
        }
    }

    private fun jsonEscape(s: String): String = buildString {
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(c)
        }
    }

    /** Baut eine OpenAI-kompatible Chat-Completions-Anfrage (JSON) mit Bild. */
    fun buildChatRequestJson(
        model: String,
        imageBytes: ByteArray,
        maxTokens: Int,
    ): String {
        val b64 = Base64.getEncoder().encodeToString(imageBytes)
        return buildString {
            append("{\"model\":\"").append(jsonEscape(model)).append("\",")
            append("\"stream\":true,\"temperature\":0.0,\"max_tokens\":").append(maxTokens).append(',')
            append("\"messages\":[{\"role\":\"user\",\"content\":[")
            append("{\"type\":\"text\",\"text\":\"\"},")
            append("{\"type\":\"image_url\",\"image_url\":{\"url\":\"data:image/jpeg;base64,")
            append(b64).append("\"}}]}]}")
        }
    }
}

/**
 * Engine-Adapter für den Nutzer-Server. Wenn [ServerBridgeSettings.enabled]
 * false ist, wirft recognize sofort einen klaren Fehler statt still zu scheitern.
 */
class ServerBridgeEngine(
    private val settings: ServerBridgeSettings,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES)
        .build(),
) : OcrEngine {

    override val id: OcrEngineId = OcrEngineId.SERVER_BRIDGE
    override val capabilities = EngineCapabilities(
        supportsPageLevel = true,
        supportsLineBoxes = false,
        streamsTokens = true,
    )

    private val bus = ProgressBus()
    override fun progress(): Flow<EngineProgress> = bus.flow

    override suspend fun recognize(image: PageImageRef, options: OcrOptions): OcrResult =
        withContext(Dispatchers.IO) {
            check(settings.enabled) {
                "Server-Bridge ist deaktiviert (Einstellungen → Server-Bridge aktivieren)."
            }
            val start = System.nanoTime()
            bus.emit(EngineProgress.Preparing(settings.baseUrl))
            val bytes = File(image.filePath).readBytes()
            val bodyJson = SseParser.buildChatRequestJson(
                model = settings.modelName.ifBlank { "local-model" },
                imageBytes = bytes,
                maxTokens = options.maxNewTokens,
            )
            val requestBuilder = Request.Builder()
                .url(settings.baseUrl.trimEnd('/') + "/chat/completions")
                .post(bodyJson.toRequestBody("application/json".toMediaType()))
                .header("Accept", "text/event-stream")
            settings.apiKey?.takeIf { it.isNotBlank() }?.let {
                requestBuilder.header("Authorization", "Bearer $it")
            }
            val text = StringBuilder()
            var tokenIndex = 0
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                check(response.isSuccessful) { "Server-HTTP ${response.code}: ${response.message}" }
                val source = response.body?.source()
                    ?: error("Server antwortete ohne Body")
                var buffered = ""
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    buffered += line + "\n"
                    if (line.isBlank()) {
                        for (fragment in SseParser.parseBlock(buffered)) {
                            if (fragment == SseParser.DONE) break
                            text.append(fragment)
                            tokenIndex++
                            bus.emit(EngineProgress.Token(fragment, tokenIndex))
                        }
                        buffered = ""
                    }
                }
            }
            val elapsed = (System.nanoTime() - start) / 1_000_000
            bus.emit(EngineProgress.Done(elapsed))
            val lines = text.toString().trim().lines().filter { it.isNotBlank() }
            OcrResult(
                engineId = id,
                regions = if (lines.isEmpty()) emptyList() else listOf(
                    TextRegion(lines = lines.map { TextLine(text = it) }),
                ),
                durationMs = elapsed,
                modelName = settings.modelName.ifBlank { settings.baseUrl },
                warnings = listOf("Ergebnis stammt vom Nutzer-Server (keine lokale Erkennung)."),
            )
        }
}
