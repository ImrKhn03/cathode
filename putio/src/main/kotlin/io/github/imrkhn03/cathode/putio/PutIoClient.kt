package io.github.imrkhn03.cathode.putio

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.parameters
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException

const val PUTIO_API = "https://api.put.io"

enum class PutIoKind { FOLDER, VIDEO, AUDIO, IMAGE, OTHER }

@Serializable
data class PutIoFile(
    val id: Long,
    val name: String,
    val kind: PutIoKind,
    val parentId: Long? = null,
    val size: Long = 0,
    val screenshot: String? = null,
    val startFromSeconds: Long? = null,
)

data class PutIoFolder(val folder: PutIoFile?, val files: List<PutIoFile>, val more: Boolean)

/** The download token goes into stream links in place of the account's own token, and never prints. */
class PutIoAccount(val username: String, internal val downloadToken: String) {
    override fun toString(): String = "PutIoAccount($username)"
}

data class PutIoLinkCode(val code: String, val qrCodeUrl: String?)

class PutIoException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { SIGNED_OUT, NOT_FOUND, UNAVAILABLE }
}

/**
 * put.io's v2 API, as its own web client calls it. [token] is read on every request so linking or
 * unlinking takes effect at once. Errors never carry a request address, because stream addresses hold a token.
 */
class PutIoClient(
    private val http: () -> HttpClient,
    private val token: () -> String?,
    val baseUrl: String = PUTIO_API,
) {
    private val client get() = http()

    suspend fun account(withToken: String? = null): PutIoAccount {
        val info = fetch(AccountDto.serializer(), withToken ?: signedIn(), listOf("account", "info"), mapOf("download_token" to "1")).info
        val download = info.downloadToken ?: throw PutIoException(PutIoException.Reason.UNAVAILABLE, "put.io sent no download token")
        return PutIoAccount(info.username, download)
    }

    /** At most [limit] entries; [PutIoFolder.more] says whether the folder holds more than that. */
    suspend fun list(parentId: Long, limit: Int = MAX_LISTED): PutIoFolder {
        val first = fetch(ListDto.serializer(), signedIn(), listOf("files", "list"), mapOf("parent_id" to "$parentId", "per_page" to "$PAGE"))
        val files = first.files.mapTo(mutableListOf()) { it.toFile() }
        var cursor = first.cursor
        while (cursor != null && files.size < limit) {
            val next = post(ListDto.serializer(), listOf("files", "list", "continue"), mapOf("cursor" to cursor), mapOf("per_page" to "$PAGE"))
            files += next.files.map { it.toFile() }
            cursor = next.cursor
        }
        return PutIoFolder(first.parent?.toFile(), files.take(limit), more = cursor != null || files.size > limit)
    }

    suspend fun file(id: Long): PutIoFile = fetch(FileEnvelope.serializer(), signedIn(), listOf("files", "$id")).file.toFile()

    suspend fun search(query: String): List<PutIoFile> =
        fetch(ListDto.serializer(), signedIn(), listOf("files", "search"), mapOf("query" to query, "per_page" to "$SEARCH_PAGE"))
            .files.map { it.toFile() }

    /** Where put.io's own apps left this file, in seconds. Null when it was never started. */
    suspend fun startFrom(id: Long): Long? =
        fetch(StartFromDto.serializer(), signedIn(), listOf("files", "$id", "start-from")).startFrom?.toLong()?.takeIf { it >= MIN_START_SECONDS }

    suspend fun saveStartFrom(id: Long, seconds: Long) {
        post(OkDto.serializer(), listOf("files", "$id", "start-from"), mapOf("time" to "$seconds"))
    }

    /** The video put.io would play after this one, such as the next episode. Null at the end. */
    suspend fun nextVideo(id: Long): Long? = try {
        fetch(NextDto.serializer(), signedIn(), listOf("files", "$id", "next-video")).next?.id
    } catch (e: PutIoException) {
        if (e.reason == PutIoException.Reason.NOT_FOUND) null else throw e
    }

    /** Starts linking without a password: the viewer types the code in at put.io/link. */
    suspend fun requestLinkCode(appId: String, clientName: String): PutIoLinkCode {
        val code = fetch(CodeDto.serializer(), null, listOf("oauth2", "oob", "code"), mapOf("app_id" to appId, "client_name" to clientName))
        return PutIoLinkCode(code.code, code.qrCodeUrl)
    }

    /** Null until the viewer has entered [code] at put.io/link. */
    suspend fun linkedToken(code: String): String? =
        fetch(TokenDto.serializer(), null, listOf("oauth2", "oob", "code", code)).oauthToken?.takeIf { it.isNotBlank() }

    private fun signedIn(): String = token() ?: throw PutIoException(PutIoException.Reason.SIGNED_OUT, "put.io is not linked")

    private suspend fun <T> fetch(
        shape: DeserializationStrategy<T>,
        auth: String?,
        path: List<String>,
        query: Map<String, String> = emptyMap(),
    ): T = read(shape) {
        client.get(address(path, query)) { auth?.let { header(HttpHeaders.Authorization, "Token $it") } }
    }

    private suspend fun <T> post(
        shape: DeserializationStrategy<T>,
        path: List<String>,
        form: Map<String, String>,
        query: Map<String, String> = emptyMap(),
    ): T {
        val auth = signedIn()
        return read(shape) {
            client.submitForm(address(path, query), parameters { form.forEach { (k, v) -> append(k, v) } }) {
                header(HttpHeaders.Authorization, "Token $auth")
            }
        }
    }

    private fun address(path: List<String>, query: Map<String, String>): String =
        URLBuilder(baseUrl).apply {
            appendPathSegments(listOf("v2") + path)
            query.forEach { (k, v) -> parameters.append(k, v) }
        }.buildString()

    private suspend fun <T> read(shape: DeserializationStrategy<T>, call: suspend () -> HttpResponse): T {
        val response = try {
            call()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            throw PutIoException(PutIoException.Reason.UNAVAILABLE, "put.io cannot be reached")
        }
        when {
            response.status == HttpStatusCode.Unauthorized -> throw PutIoException(PutIoException.Reason.SIGNED_OUT, "put.io no longer accepts this link")
            response.status == HttpStatusCode.NotFound -> throw PutIoException(PutIoException.Reason.NOT_FOUND, "put.io has no such file")
            !response.status.isSuccess() -> throw PutIoException(PutIoException.Reason.UNAVAILABLE, "put.io answered ${response.status.value}")
        }
        return try {
            JSON.decodeFromString(shape, response.bodyAsText())
        } catch (_: SerializationException) {
            throw PutIoException(PutIoException.Reason.UNAVAILABLE, "put.io sent something unexpected")
        } catch (_: IllegalArgumentException) {
            throw PutIoException(PutIoException.Reason.UNAVAILABLE, "put.io sent something unexpected")
        }
    }

    companion object {
        const val MAX_LISTED = 1_000
        private const val PAGE = 200
        private const val SEARCH_PAGE = 50
        private const val MIN_START_SECONDS = 2L
        private val JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}

/** HLS lets put.io serve any video, in any container, as something the TV can play, with its subtitles. */
fun putIoVideoUrl(baseUrl: String, fileId: Long, account: PutIoAccount): String =
    streamAddress(baseUrl, fileId, "hls/media.m3u8", account)

fun putIoAudioUrl(baseUrl: String, fileId: Long, account: PutIoAccount): String =
    streamAddress(baseUrl, fileId, "stream.mp3", account)

private fun streamAddress(baseUrl: String, fileId: Long, resource: String, account: PutIoAccount): String =
    URLBuilder(baseUrl).apply {
        appendPathSegments(listOf("v2", "files", "$fileId") + resource.split('/'))
        parameters.append("oauth_token", account.downloadToken)
    }.buildString()

/** File names as people would say them: "The.Show.S01E02.1080p.mkv" becomes "The Show S01E02 1080p". */
fun putIoTitle(name: String, kind: PutIoKind): String {
    val bare = if (kind == PutIoKind.FOLDER) name else name.substringBeforeLast('.', name)
    val spaced = if (' ' !in bare && ('.' in bare || '_' in bare)) bare.replace('.', ' ').replace('_', ' ') else bare
    return spaced.trim().ifEmpty { name }
}

@Serializable
private class FileDto(
    val id: Long,
    val name: String,
    @SerialName("file_type") val fileType: String = "FILE",
    @SerialName("parent_id") val parentId: Long? = null,
    val size: Long = 0,
    val screenshot: String? = null,
    @SerialName("start_from") val startFrom: Double? = null,
) {
    fun toFile() = PutIoFile(
        id = id,
        name = name,
        kind = when (fileType) {
            "FOLDER" -> PutIoKind.FOLDER
            "VIDEO" -> PutIoKind.VIDEO
            "AUDIO" -> PutIoKind.AUDIO
            "IMAGE" -> PutIoKind.IMAGE
            else -> PutIoKind.OTHER
        },
        parentId = parentId,
        size = size,
        screenshot = screenshot?.takeIf { it.startsWith("https://") },
        startFromSeconds = startFrom?.toLong()?.takeIf { it > 1 },
    )
}

@Serializable
private class ListDto(val files: List<FileDto> = emptyList(), val parent: FileDto? = null, val cursor: String? = null)

@Serializable
private class FileEnvelope(val file: FileDto)

@Serializable
private class AccountDto(val info: Info) {
    @Serializable
    class Info(val username: String = "", @SerialName("download_token") val downloadToken: String? = null)
}

@Serializable
private class StartFromDto(@SerialName("start_from") val startFrom: Double? = null)

@Serializable
private class NextDto(@SerialName("next_video") val next: Next? = null) {
    @Serializable
    class Next(val id: Long)
}

@Serializable
private class CodeDto(val code: String, @SerialName("qr_code_url") val qrCodeUrl: String? = null)

@Serializable
private class TokenDto(@SerialName("oauth_token") val oauthToken: String? = null)

@Serializable
private class OkDto(val status: String = "OK")
