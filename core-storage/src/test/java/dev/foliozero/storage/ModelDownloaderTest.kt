package dev.foliozero.storage

import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest

class ModelDownloaderTest {

    private lateinit var serverSocket: ServerSocket
    @Volatile private var serverRunning: Boolean = false
    private lateinit var payload: ByteArray
    private var baseUrl: String = ""

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Before
    fun setUp() {
        payload = ByteArray(200_000) { (it % 251).toByte() }
        serverSocket = ServerSocket(0)
        serverRunning = true
        baseUrl = "http://127.0.0.1:${serverSocket.localPort}/model.bin"
        // Minimaler HTTP-Server auf Raw-Sockets (com.sun.net.httpserver ist
        // im Android-Unit-Test-Classpath nicht verfügbar): beantwortet
        // GET /model.bin mit 200 oder 206 (Range) wie ein echter CDN-Server.
        thread(isDaemon = true, name = "test-http-server") {
            while (serverRunning) {
                try {
                    val socket = serverSocket.accept()
                    handleConnection(socket)
                } catch (t: Throwable) {
                    if (serverRunning) System.err.println("Test-Server: $t")
                }
            }
        }
    }

    private fun handleConnection(socket: Socket) {
        socket.use { sock ->
            val reader = sock.getInputStream().bufferedReader()
            var rangeStart: Long? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeStart = line.substringAfter("bytes=").substringBefore("-").trim().toLongOrNull()
                }
            }
            val out = sock.getOutputStream()
            val start = rangeStart ?: 0L
            val body = payload.copyOfRange(start.toInt(), payload.size)
            val status = if (rangeStart != null) "206 Partial Content" else "200 OK"
            val headers = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
                if (rangeStart != null) {
                    append("Content-Range: bytes ").append(start).append('-')
                        .append(payload.size - 1).append('/').append(payload.size).append("\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toByteArray(Charsets.US_ASCII))
            out.write(body)
            out.flush()
        }
    }

    @After
    fun tearDown() {
        serverRunning = false
        try { serverSocket.close() } catch (_: Throwable) {}
    }

    private fun tempDir(): File = Files.createTempDirectory("foliozero-dl").toFile()

    @Test
    fun downloadsAndVerifiesHash() {
        val dest = File(tempDir(), "model.bin")
        val result = ModelDownloader().download(baseUrl, dest, sha256(payload))
        assertTrue(result is ModelDownloader.Result.Success)
        assertEquals(payload.size.toLong(), dest.length())
        assertEquals(sha256(payload), ModelDownloader.sha256Hex(dest))
    }

    @Test
    fun hashMismatchDeletesPartAndReports() {
        val dest = File(tempDir(), "model.bin")
        val wrong = "00".repeat(32)
        val result = ModelDownloader().download(baseUrl, dest, wrong)
        assertTrue(result is ModelDownloader.Result.HashMismatch)
        assertFalse(dest.exists())
        assertFalse(File(dest.parentFile, "model.bin.part").exists())
    }

    @Test
    fun resumesFromPartFile() {
        val dir = tempDir()
        val dest = File(dir, "model.bin")
        val part = File(dir, "model.bin.part")
        part.writeBytes(payload.copyOfRange(0, 50_000))
        val result = ModelDownloader().download(baseUrl, dest, sha256(payload))
        assertTrue("Resume-Ergebnis: $result", result is ModelDownloader.Result.Success)
        assertEquals(payload.size.toLong(), dest.length())
    }

    @Test
    fun cancellationStopsDownload() {
        val dest = File(tempDir(), "model.bin")
        val result = ModelDownloader(bufferSize = 1024).download(
            baseUrl, dest, sha256(payload), isCancelled = { true },
        )
        assertEquals(ModelDownloader.Result.Cancelled, result)
        assertFalse(dest.exists())
    }

    @Test
    fun contentRangeParsing() {
        assertEquals(123_456L, ModelDownloader.parseTotalFromContentRange("bytes 0-100/123456"))
        assertEquals(null, ModelDownloader.parseTotalFromContentRange("bytes 0-100/*"))
        assertEquals(null, ModelDownloader.parseTotalFromContentRange(null))
    }

    @Test
    fun catalogCcBySaEntriesAreExternalOnly() {
        val cc = ModelCatalog.entries.filter { it.licenseNeedsAttributionDialog }
        assertTrue(cc.isNotEmpty())
        assertTrue(cc.all { it.externalDownloadOnly })
        val apache = ModelCatalog.entries.filter { !it.licenseNeedsAttributionDialog }
        assertTrue(apache.all { it.license == "Apache-2.0" })
    }
}
