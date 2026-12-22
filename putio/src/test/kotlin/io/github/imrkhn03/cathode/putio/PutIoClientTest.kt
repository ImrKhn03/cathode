package io.github.imrkhn03.cathode.putio

import io.github.imrkhn03.cathode.putio.FakePutIo.Companion.ACCOUNT
import io.github.imrkhn03.cathode.putio.FakePutIo.Companion.DOWNLOAD
import io.github.imrkhn03.cathode.putio.FakePutIo.Companion.TOKEN
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PutIoClientTest {
    private val putIo = FakePutIo()

    private suspend fun refused(call: suspend () -> Any?): PutIoException = try {
        call()
        throw AssertionError("Expected put.io to refuse")
    } catch (e: PutIoException) {
        e
    }

    @Test
    fun `a folder is read across pages with the link sent as a token`() = runTest {
        putIo.on(
            "/v2/files/list",
            """{"files":[
                {"id":10,"name":"Shows","file_type":"FOLDER","parent_id":5,"size":0,"screenshot":null},
                {"id":11,"name":"Film.2024.1080p.mkv","file_type":"VIDEO","parent_id":5,"size":900,"screenshot":"https://put.io/s/11.jpg","start_from":620.4},
                {"id":12,"name":"song.flac","file_type":"AUDIO","parent_id":5,"size":40},
                {"id":13,"name":"notes.pdf","file_type":"PDF","parent_id":5,"size":2,"screenshot":"http://insecure/13.jpg"}],
              "parent":{"id":5,"name":"Videos","file_type":"FOLDER","parent_id":0,"size":0},
              "cursor":"page-2","status":"OK","new_field":"ignored"}""",
        )
        putIo.on("/v2/files/list/continue", """{"files":[{"id":14,"name":"cover.jpg","file_type":"IMAGE"}],"cursor":null,"status":"OK"}""")

        val folder = putIo.api().list(5)

        assertEquals(listOf("/v2/files/list", "/v2/files/list/continue"), putIo.paths())
        assertTrue(putIo.requests.all { it.headers[HttpHeaders.Authorization] == "Token $TOKEN" })
        assertEquals("5", putIo.requests[0].url.parameters["parent_id"])
        assertEquals("cursor=page-2", putIo.form(putIo.requests[1]))
        assertEquals("Videos", folder.folder?.name)
        assertEquals(
            listOf(PutIoKind.FOLDER, PutIoKind.VIDEO, PutIoKind.AUDIO, PutIoKind.OTHER, PutIoKind.IMAGE),
            folder.files.map { it.kind },
        )
        assertEquals("https://put.io/s/11.jpg", folder.files[1].screenshot)
        assertEquals(620L, folder.files[1].startFromSeconds)
        assertNull("only secure pictures are kept", folder.files[3].screenshot)
        assertFalse(folder.more)
    }

    @Test
    fun `a huge folder stops at the limit and says there is more`() = runTest {
        putIo.on("/v2/files/list", """{"files":[{"id":1,"name":"a","file_type":"VIDEO"},{"id":2,"name":"b","file_type":"VIDEO"}],"cursor":"more","status":"OK"}""")
        putIo.on("/v2/files/list/continue", """{"files":[{"id":3,"name":"c","file_type":"VIDEO"},{"id":4,"name":"d","file_type":"VIDEO"}],"cursor":"more","status":"OK"}""")

        val folder = putIo.api().list(0, limit = 3)

        assertEquals(listOf(1L, 2L, 3L), folder.files.map { it.id })
        assertTrue(folder.more)
        assertEquals(2, putIo.requests.size)
    }

    @Test
    fun `a revoked link is told apart, and no error repeats the token`() = runTest {
        putIo.on("/v2/files/list", """{"error_type":"invalid_grant"}""", HttpStatusCode.Unauthorized)

        val error = refused { putIo.api().list(0) }

        assertEquals(PutIoException.Reason.SIGNED_OUT, error.reason)
        assertFalse(error.message!!.contains(TOKEN))
        assertFalse(error.message!!.contains("http"))
    }

    @Test
    fun `no link means no request at all`() = runTest {
        val error = refused { putIo.api { null }.list(0) }

        assertEquals(PutIoException.Reason.SIGNED_OUT, error.reason)
        assertTrue(putIo.requests.isEmpty())
    }

    @Test
    fun `an unreachable put io and a garbled answer are both unavailable`() = runTest {
        putIo.unreachable = true
        assertEquals(PutIoException.Reason.UNAVAILABLE, refused { putIo.api().list(0) }.reason)
        putIo.unreachable = false
        putIo.on("/v2/files/search", "<html>maintenance</html>")
        assertEquals(PutIoException.Reason.UNAVAILABLE, refused { putIo.api().search("x") }.reason)
        putIo.on("/v2/files/7", "{}", HttpStatusCode.BadGateway)
        assertEquals(PutIoException.Reason.UNAVAILABLE, refused { putIo.api().file(7) }.reason)
    }

    @Test
    fun `stream links carry the download token and never the account's own`() = runTest {
        putIo.on("/v2/account/info", ACCOUNT)

        val account = putIo.api().account()

        assertEquals("1", putIo.requests.single().url.parameters["download_token"])
        assertEquals("imran", account.username)
        assertFalse(account.toString().contains(DOWNLOAD))
        val video = putIoVideoUrl(PUTIO_API, 42, account)
        val audio = putIoAudioUrl(PUTIO_API, 43, account)
        assertEquals("https://api.put.io/v2/files/42/hls/media.m3u8?oauth_token=$DOWNLOAD", video)
        assertEquals("https://api.put.io/v2/files/43/stream.mp3?oauth_token=$DOWNLOAD", audio)
        assertFalse(video.contains(TOKEN))
    }

    @Test
    fun `search asks put io once with the words as typed`() = runTest {
        putIo.on("/v2/files/search", """{"files":[{"id":9,"name":"Dune Part Two.mkv","file_type":"VIDEO"}],"cursor":null,"total":1,"status":"OK"}""")

        val found = putIo.api().search("dune part two")

        assertEquals("dune part two", putIo.requests.single().url.parameters["query"])
        assertEquals(listOf(9L), found.map { it.id })
    }

    @Test
    fun `resume points are read and written in seconds`() = runTest {
        putIo.on("/v2/files/8/start-from", """{"start_from":1312.6,"status":"OK"}""")
        putIo.on("/v2/files/9/start-from", """{"start_from":0,"status":"OK"}""")
        val api = putIo.api()

        assertEquals(1312L, api.startFrom(8))
        assertNull("never started", api.startFrom(9))
        api.saveStartFrom(8, 1400)
        assertEquals("time=1400", putIo.form(putIo.requests.last()))
        assertEquals("POST", putIo.requests.last().method.value)
    }

    @Test
    fun `the next episode is found, and the last one has none`() = runTest {
        putIo.on("/v2/files/20/next-video", """{"next_video":{"id":21,"name":"S01E02.mkv","parent_id":3},"status":"OK"}""")
        val api = putIo.api()

        assertEquals(21L, api.nextVideo(20))
        assertNull(api.nextVideo(22))
    }

    @Test
    fun `linking asks for a code without any token and then waits for one`() = runTest {
        putIo.on("/v2/oauth2/oob/code", """{"code":"X7K2Q","qr_code_url":"https://api.put.io/qrcode/X7K2Q","status":"OK"}""")
        putIo.on("/v2/oauth2/oob/code/X7K2Q", """{"oauth_token":null,"status":"OK"}""")
        val api = putIo.api { null }

        val code = api.requestLinkCode("1234", "Cathode TV")

        assertEquals(PutIoLinkCode("X7K2Q", "https://api.put.io/qrcode/X7K2Q"), code)
        assertEquals("1234", putIo.requests[0].url.parameters["app_id"])
        assertEquals("Cathode TV", putIo.requests[0].url.parameters["client_name"])
        assertNull(api.linkedToken("X7K2Q"))
        assertTrue(putIo.requests.none { it.headers[HttpHeaders.Authorization] != null })
    }

    @Test
    fun `file names read the way people say them`() {
        assertEquals("The Show S01E02 1080p", putIoTitle("The.Show.S01E02.1080p.mkv", PutIoKind.VIDEO))
        assertEquals("My Holiday", putIoTitle("My Holiday.mp4", PutIoKind.VIDEO))
        assertEquals("home_videos 2024", putIoTitle("home_videos 2024", PutIoKind.FOLDER))
        assertEquals("a folder keeps its dots as words, not as an extension", "Season 1", putIoTitle("Season.1", PutIoKind.FOLDER))
        assertEquals("README", putIoTitle("README", PutIoKind.OTHER))
    }
}
