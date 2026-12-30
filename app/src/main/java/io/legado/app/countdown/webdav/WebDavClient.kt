package io.legado.app.countdown.webdav

import android.net.Uri
import android.util.Base64
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import javax.net.ssl.SSLException

/**
 * Minimal WebDAV client for Markdown countdown documents and JSON coordination files. Uses standard HTTP conditional PUT
 * requests to coordinate concurrent Android writers of the shared version index.
 */
internal class WebDavClient(private val config: WebDavStore.Config) {

    enum class Failure { CONFIG, AUTH, NOT_FOUND, SERVER, NETWORK, TLS, BUSY }

    class WebDavException(val failure: Failure, val httpCode: Int = 0) :
        Exception("WebDAV $failure ($httpCode)")

    data class RemoteFile(val content: String, val etag: String?)

    private val base: String = config.baseUrl.trim().let {
        if (it.endsWith("/")) it else "$it/"
    }

    fun upload(fileName: String, payload: String) {
        val connection = open(fileUrl(fileName), "PUT")
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", contentType(fileName))
        val bytes = payload.toByteArray(StandardCharsets.UTF_8)
        connection.setFixedLengthStreamingMode(bytes.size)
        try {
            connection.outputStream.use { it.write(bytes) }
            requireSuccess(connection)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Atomically creates a resource only when it does not already exist.
     * A server that does not honor If-None-Match is rejected rather than silently
     * allowing two clients to believe they own the same lock.
     */
    fun uploadIfAbsent(fileName: String, payload: String): Boolean {
        val connection = open(fileUrl(fileName), "PUT")
        connection.doOutput = true
        connection.setRequestProperty("If-None-Match", "*")
        connection.setRequestProperty("Content-Type", contentType(fileName))
        val bytes = payload.toByteArray(StandardCharsets.UTF_8)
        connection.setFixedLengthStreamingMode(bytes.size)
        try {
            connection.outputStream.use { it.write(bytes) }
            val code = runCatching { connection.responseCode }.getOrElse { throw translate(it) }
            return when (code) {
                201 -> true
                412 -> false
                401, 403 -> throw WebDavException(Failure.AUTH, code)
                else -> throw WebDavException(Failure.BUSY, code)
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Replaces a resource only while its ETag still matches the value read by this client. */
    fun uploadIfMatch(fileName: String, payload: String, etag: String): Boolean {
        val connection = open(fileUrl(fileName), "PUT")
        connection.doOutput = true
        connection.setRequestProperty("If-Match", etag)
        connection.setRequestProperty("Content-Type", contentType(fileName))
        val bytes = payload.toByteArray(StandardCharsets.UTF_8)
        connection.setFixedLengthStreamingMode(bytes.size)
        try {
            connection.outputStream.use { it.write(bytes) }
            val code = runCatching { connection.responseCode }.getOrElse { throw translate(it) }
            return when {
                code in 200..299 -> true
                code == 412 -> false
                code == 401 || code == 403 -> throw WebDavException(Failure.AUTH, code)
                else -> throw WebDavException(Failure.SERVER, code)
            }
        } finally {
            connection.disconnect()
        }
    }

    fun download(fileName: String): String = downloadWithEtag(fileName).content

    fun downloadWithEtag(fileName: String): RemoteFile {
        val connection = open(fileUrl(fileName), "GET")
        try {
            requireSuccess(connection)
            val etag = connection.getHeaderField("ETag")
            if (connection.contentLengthLong > MAX_DOWNLOAD_BYTES) {
                throw WebDavException(Failure.SERVER, 413)
            }
            val bytes = connection.inputStream.use { stream ->
                readBounded(stream, MAX_DOWNLOAD_BYTES)
            }
            return RemoteFile(String(bytes, StandardCharsets.UTF_8), etag)
        } finally {
            connection.disconnect()
        }
    }

    fun delete(fileName: String) {
        val connection = open(fileUrl(fileName), "DELETE")
        try {
            val code = runCatching { connection.responseCode }.getOrElse { throw translate(it) }
            if (code !in 200..299 && code != 404) {
                when (code) {
                    401, 403 -> throw WebDavException(Failure.AUTH, code)
                    else -> throw WebDavException(Failure.SERVER, code)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Deletes a resource only while its ETag still matches the value read by this client. */
    fun deleteIfMatch(fileName: String, etag: String): Boolean {
        val connection = open(fileUrl(fileName), "DELETE")
        connection.setRequestProperty("If-Match", etag)
        try {
            val code = runCatching { connection.responseCode }.getOrElse { throw translate(it) }
            return when {
                code in 200..299 || code == 404 -> true
                code == 412 -> false
                code == 401 || code == 403 -> throw WebDavException(Failure.AUTH, code)
                else -> throw WebDavException(Failure.SERVER, code)
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Confirms the folder exists and the credentials are accepted. */
    fun probe() {
        val connection = open(base, "OPTIONS")
        try {
            val code = runCatching { connection.responseCode }
                .getOrElse { throw translate(it) }
            when (code) {
                in 200..299 -> Unit
                401, 403 -> throw WebDavException(Failure.AUTH, code)
                404 -> throw WebDavException(Failure.NOT_FOUND, code)
                else -> throw WebDavException(Failure.SERVER, code)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun fileUrl(fileName: String): String = base + Uri.encode(fileName)

    private fun requireSuccess(connection: HttpURLConnection) {
        val code = runCatching { connection.responseCode }
            .getOrElse { throw translate(it) }
        when {
            code in 200..299 -> Unit
            code == 401 || code == 403 -> throw WebDavException(Failure.AUTH, code)
            code == 404 -> throw WebDavException(Failure.NOT_FOUND, code)
            else -> {
                runCatching { connection.errorStream?.close() }
                throw WebDavException(Failure.SERVER, code)
            }
        }
    }

    private fun translate(error: Throwable): WebDavException = when (error) {
        is WebDavException -> error
        is SSLException -> WebDavException(Failure.TLS)
        is IOException -> WebDavException(Failure.NETWORK)
        else -> WebDavException(Failure.SERVER)
    }

    private fun open(url: String, method: String): HttpURLConnection {
        val parsed = runCatching { URL(url) }.getOrElse { throw WebDavException(Failure.CONFIG) }
        if (parsed.protocol != "https") {
            throw WebDavException(Failure.CONFIG)
        }
        if (parsed.host.isNullOrBlank()) throw WebDavException(Failure.CONFIG)
        return (parsed.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("User-Agent", "CountAway-WebDAV")
            if (config.userName.isNotBlank() || config.password.isNotBlank()) {
                val raw = "${config.userName}:${config.password}"
                setRequestProperty(
                    "Authorization",
                    "Basic " + Base64.encodeToString(raw.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP),
                )
            }
        }
    }

    companion object {
        const val FILE_NAME = "countaways.md"
        const val LEGACY_FILE_NAME = "countaways.json"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        internal const val MAX_DOWNLOAD_BYTES = 16 * 1024 * 1024

        internal fun readBounded(input: InputStream, maxBytes: Int): ByteArray {
            require(maxBytes >= 0)
            val output = java.io.ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) {
                    val single = input.read()
                    if (single < 0) break
                    if (total == maxBytes) throw WebDavException(Failure.SERVER, 413)
                    output.write(single)
                    total++
                    continue
                }
                if (total > maxBytes - count) {
                    throw WebDavException(Failure.SERVER, 413)
                }
                output.write(buffer, 0, count)
                total += count
            }
            return output.toByteArray()
        }

        private fun contentType(fileName: String): String =
            if (fileName.endsWith(".md", ignoreCase = true)) "text/markdown; charset=utf-8"
            else "application/json; charset=utf-8"
    }
}
