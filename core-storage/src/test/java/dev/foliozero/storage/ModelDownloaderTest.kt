package dev.foliozero.storage

import com.sun.net.httpserver.HttpServer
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

    private lateinit var server: HttpServer
    private lateinit var payload: ByteArray
    private var baseUrl: String = ""

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Before
    fun setUp() {
        payload = ByteArray(200_000) { (it % 251).toByte() }
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/model.bin") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            try {
                if (range != null && range.startsWith("bytes=")) {
                    val start = range.removePrefix("bytes=").substringBefore("-").toLong()
                    val body = payload.copyOfRange(start.toInt(), payload.size)
                    exchange.responseHeaders.set("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                    exchange.sendResponseHeaders(206, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                } else {
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { it.write(payload) }
                }
            } finally {
                exchange.close()
            }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}/model.bin"
    }

    @After
    fun tearDown() {
        server.stop(0)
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
