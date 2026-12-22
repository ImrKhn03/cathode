package io.github.imrkhn03.cathode.putio

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import java.io.IOException

/** put.io as its API answers, one queue of answers per path, so a test can script a conversation. */
class FakePutIo {
    class Answer(val status: HttpStatusCode, val body: String)

    val requests = mutableListOf<HttpRequestData>()
    private val answers = mutableMapOf<String, ArrayDeque<Answer>>()
    var unreachable = false

    fun on(path: String, body: String, status: HttpStatusCode = HttpStatusCode.OK) {
        answers.getOrPut(path) { ArrayDeque() }.addLast(Answer(status, body))
    }

    fun paths(): List<String> = requests.map { it.url.encodedPath }

    fun form(request: HttpRequestData): String = when (val body = request.body) {
        is OutgoingContent.ByteArrayContent -> body.bytes().decodeToString()
        else -> ""
    }

    val client = HttpClient(
        MockEngine { request ->
            requests += request
            if (unreachable) throw IOException("no route to host")
            val queue = answers[request.url.encodedPath]
            val answer = when {
                queue == null || queue.isEmpty() -> Answer(HttpStatusCode.NotFound, """{"status":"ERROR"}""")
                queue.size == 1 -> queue.first()
                else -> queue.removeFirst()
            }
            respond(answer.body, answer.status, headersOf(HttpHeaders.ContentType, "application/json"))
        },
    )

    fun api(token: () -> String? = { TOKEN }) = PutIoClient({ client }, token)

    companion object {
        const val TOKEN = "oauth-secret-123"
        const val DOWNLOAD = "download-456"
        const val ACCOUNT = """{"info":{"username":"imran","download_token":"$DOWNLOAD"},"status":"OK"}"""
    }
}
