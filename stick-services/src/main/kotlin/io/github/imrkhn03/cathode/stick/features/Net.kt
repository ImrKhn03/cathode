package io.github.imrkhn03.cathode.stick.features

import io.github.imrkhn03.cathode.stick.core.albumAddressAllowed
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One HTTP client for every feature. It is built on first use, off the main thread. */
internal class Net {
    val client: HttpClient by lazy {
        HttpClient(CIO) {
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = CONNECT_MS
                socketTimeoutMillis = SOCKET_MS
                requestTimeoutMillis = REQUEST_MS
            }
        }
    }

    /** Throws [IOException] when the address does not answer with a body of at most [maxBytes]. */
    suspend fun text(url: String, maxBytes: Int, userAgent: String = USER_AGENT, homeHttp: Boolean = false): String =
        bytes(url, maxBytes, userAgent, homeHttp).decodeToString()

    /** Throws [IOException] when the address does not answer with a body of at most [maxBytes]. */
    suspend fun bytes(url: String, maxBytes: Int, userAgent: String = USER_AGENT, homeHttp: Boolean = false): ByteArray {
        val bytes = ByteArrayOutputStream()
        fetch(url, maxBytes.toLong(), userAgent, REQUEST_MS, bytes, homeHttp)
        return bytes.toByteArray()
    }

    /** Throws [IOException] and removes [target] when the download fails or grows past [maxBytes]. */
    suspend fun download(url: String, target: File, maxBytes: Long, userAgent: String = USER_AGENT, homeHttp: Boolean = false) {
        try {
            withContext(Dispatchers.IO) {
                target.parentFile?.mkdirs()
                target.outputStream().use { fetch(url, maxBytes, userAgent, DOWNLOAD_MS, it, homeHttp) }
            }
        } catch (e: IOException) {
            target.delete()
            throw e
        } catch (e: CancellationException) {
            target.delete()
            throw e
        }
    }

    /** With [homeHttp], plain http is allowed to an address on the home network, where a NAS lives. */
    private suspend fun fetch(url: String, maxBytes: Long, userAgent: String, timeoutMs: Long, into: OutputStream, homeHttp: Boolean = false) {
        val allowed = if (homeHttp) albumAddressAllowed(url) else url.startsWith("https://", ignoreCase = true)
        if (!allowed) throw IOException("Only https addresses, or http ones on the home network, are fetched")
        try {
            withContext(Dispatchers.IO) {
                client.prepareGet(url) {
                    header(HttpHeaders.UserAgent, userAgent)
                    timeout { requestTimeoutMillis = timeoutMs }
                }.execute { response -> copy(response, maxBytes, into) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("The address could not be reached", e)
        }
    }

    private suspend fun copy(response: HttpResponse, maxBytes: Long, into: OutputStream) {
        if (!response.status.isSuccess()) throw IOException("The server answered ${response.status.value}")
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        while (true) {
            val read = channel.readAvailable(buffer, 0, buffer.size)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("The reply is larger than the TV accepts")
            into.write(buffer, 0, read)
        }
    }

    private companion object {
        const val USER_AGENT = "cathode"
        const val CONNECT_MS = 15_000L
        const val SOCKET_MS = 60_000L
        const val REQUEST_MS = 120_000L
        const val DOWNLOAD_MS = 20 * 60_000L
        const val BUFFER_BYTES = 64 * 1024
    }
}
