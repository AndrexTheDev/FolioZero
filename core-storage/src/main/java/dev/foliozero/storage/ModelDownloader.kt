package dev.foliozero.storage

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * SHA-256-verifizierter, resumbarer Modell-Downloader (nur JDK-Boardmittel,
 * daher ohne Android-API in JVM-Unit-Tests prüfbar).
 *
 * Ablauf:
 * 1. Ist Zieldatei bereits vorhanden und SHA-256 korrekt → fertig (kein Netz).
 * 2. Sonst HTTP-Range-Resume auf `<ziel>.part` (serverseitig unterstützt?),
 *    sonst Neustart der `.part`-Datei.
 * 3. Nach Abschluss SHA-256 prüfen; nur bei Treffer atomar umbenennen
 *    (`.part` → Ziel). Bei Mismatch wird die `.part` gelöscht.
 *
 * Cancellation: stoppt zwischen Chunks; unvollständige `.part` bleibt für
 * spätere Fortsetzung liegen (korrupt wird sie erst durch Hash-Mismatch).
 */
class ModelDownloader(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val bufferSize: Int = 64 * 1024,
) {

    sealed interface Result {
        data class Success(val file: File, val bytes: Long) : Result
        data class HttpError(val code: Int, val message: String) : Result
        data class HashMismatch(val expected: String, val actual: String) : Result
        data class IoError(val message: String) : Result
        data object Cancelled : Result
    }

    /**
     * @param isCancelled Cooperative-Abbruchprüfung (z. B. `scope.isActive`).
     * @param onProgress (bytesWritten inkl. Resume-Offset, totalBytes oder -1).
     */
    fun download(
        url: String,
        destination: File,
        expectedSha256: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Result {
        destination.parentFile?.mkdirs()
        if (destination.exists() && expectedSha256 != null) {
            val existing = sha256Hex(destination)
            if (existing.equals(expectedSha256, ignoreCase = true)) {
                return Result.Success(destination, destination.length())
            }
        }
        val part = File(destination.parentFile, destination.name + ".part")
        var offset = if (part.exists()) part.length() else 0L
        var total = -1L

        var connection: HttpURLConnection? = null
        try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "FolioZero-ModelDownloader/1.0")
                if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
            }
            connection = conn
            val code = conn.responseCode
            when (code) {
                HttpURLConnection.HTTP_PARTIAL -> {
                    // Resume: Content-Range "bytes <start>-<end>/<total>"
                    total = parseTotalFromContentRange(conn.getHeaderField("Content-Range"))
                        ?: (offset + conn.contentLengthLong.coerceAtLeast(0))
                }
                HttpURLConnection.HTTP_OK -> {
                    // Server ignoriert Range (oder frischer Download) → von vorn.
                    offset = 0L
                    part.delete()
                    total = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
                }
                else -> return Result.HttpError(code, conn.responseMessage ?: "HTTP $code")
            }
            if (total < 0) total = parseTotalFromContentRange(conn.getHeaderField("Content-Range")) ?: -1L

            RandomAccessFile(part, "rw").use { raf ->
                raf.seek(offset)
                conn.inputStream.use { input ->
                    val buffer = ByteArray(bufferSize)
                    var written = offset
                    while (true) {
                        if (isCancelled()) return Result.Cancelled
                        val read = input.read(buffer)
                        if (read < 0) break
                        raf.write(buffer, 0, read)
                        written += read
                        onProgress(written, total)
                    }
                }
            }
            if (expectedSha256 != null) {
                val actual = sha256Hex(part)
                if (!actual.equals(expectedSha256, ignoreCase = true)) {
                    part.delete()
                    return Result.HashMismatch(expectedSha256.lowercase(), actual)
                }
            }
            part.renameTo(destination) // gleiche FS (gleiches Verzeichnis) → atomar genug
            return Result.Success(destination, destination.length())
        } catch (ioe: IOException) {
            return Result.IoError(ioe.message ?: ioe.toString())
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        fun parseTotalFromContentRange(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val totalPart = header.substringAfterLast('/').trim()
            return totalPart.toLongOrNull()?.takeIf { it >= 0 }
        }

        fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
