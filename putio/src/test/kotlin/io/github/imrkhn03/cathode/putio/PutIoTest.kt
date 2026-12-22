package io.github.imrkhn03.cathode.putio

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.pairing.allows
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.putio.FakePutIo.Companion.ACCOUNT
import io.github.imrkhn03.cathode.putio.FakePutIo.Companion.DOWNLOAD
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PutIoTest {
    private val fake = FakePutIo()
    private val login = MemoryLogin()
    private val played = mutableListOf<PutIoPlayback>()

    private class MemoryLogin(override var token: String? = null, override var appId: String? = null) : PutIoLogin {
        override fun keep(token: String) {
            this.token = token
        }

        override fun forget() {
            token = null
        }
    }

    private fun TestScope.putIo() = PutIo(
        client = PutIoClient({ fake.client }, { login.token }),
        login = login,
        screen = { played += it; true },
        scope = backgroundScope,
        clientName = "Cathode TV",
        pollMs = 1_000,
    )

    private val owner = Caller("o", "Owner", DeviceRole.OWNER)
    private val household = Caller("h", "Sam", DeviceRole.HOUSEHOLD)

    @Test
    fun `linking by code finishes on its own once the code is typed in at put io`() = runTest {
        login.appId = "1234"
        fake.on("/v2/oauth2/oob/code", """{"code":"X7K2Q","qr_code_url":"https://api.put.io/qr/X7K2Q","status":"OK"}""")
        fake.on("/v2/oauth2/oob/code/X7K2Q", """{"oauth_token":null,"status":"OK"}""")
        fake.on("/v2/oauth2/oob/code/X7K2Q", """{"oauth_token":null,"status":"OK"}""")
        fake.on("/v2/oauth2/oob/code/X7K2Q", """{"oauth_token":"fresh-token","status":"OK"}""")
        fake.on("/v2/account/info", ACCOUNT)
        val putIo = putIo()

        val waiting = putIo.startLinking()
        assertEquals(PutIoLink.Waiting("X7K2Q", "https://api.put.io/qr/X7K2Q"), putIo.link.value)
        assertEquals("X7K2Q", waiting.code)
        putIo.link.first { it is PutIoLink.Linked }

        assertEquals("fresh-token", login.token)
        assertEquals(PutIoLink.Linked("imran"), putIo.link.value)
    }

    @Test
    fun `linking gives up when the code is never typed in, or put io forgets it`() = runTest {
        login.appId = "1234"
        fake.on("/v2/oauth2/oob/code", """{"code":"X7K2Q","status":"OK"}""")
        fake.on("/v2/oauth2/oob/code/X7K2Q", """{"oauth_token":null,"status":"OK"}""")
        val putIo = PutIo(PutIoClient({ fake.client }, { login.token }), login, { true }, backgroundScope, "Cathode TV", pollMs = 1_000, linkTimeoutMs = 3_000)

        putIo.startLinking()
        putIo.link.first { it == PutIoLink.Unlinked }

        assertEquals(3, fake.paths().count { it == "/v2/oauth2/oob/code/X7K2Q" })
        assertNull(login.token)
    }

    @Test
    fun `without an app id linking by code is refused and a pasted token still works`() = runTest {
        fake.on("/v2/account/info", ACCOUNT)
        val putIo = putIo()

        val refused = runCatching { putIo.startLinking() }.exceptionOrNull() as PutIoException
        assertFalse(putIo.canLinkByCode)
        assertTrue(refused.message!!.contains("app ID"))

        assertEquals(PutIoLink.Linked("imran"), putIo.linkWithToken("  pasted-token  "))
        assertEquals("pasted-token", login.token)
    }

    @Test
    fun `a pasted token put io refuses is not kept`() = runTest {
        fake.on("/v2/account/info", "{}", HttpStatusCode.Unauthorized)
        val putIo = putIo()

        assertTrue(runCatching { putIo.linkWithToken("wrong") }.isFailure)
        assertNull(login.token)
        assertEquals(PutIoLink.Unlinked, putIo.link.value)
    }

    @Test
    fun `a video plays as hls from where put io left it, under its own key`() = runTest {
        login.token = "t"
        fake.on("/v2/files/42", """{"file":{"id":42,"name":"The.Show.S01E01.mkv","file_type":"VIDEO","start_from":600},"status":"OK"}""")
        fake.on("/v2/account/info", ACCOUNT)
        val putIo = putIo()

        putIo.play(42)

        val playback = played.single()
        assertEquals("The Show S01E01", playback.title)
        assertEquals("https://api.put.io/v2/files/42/hls/media.m3u8?oauth_token=$DOWNLOAD", playback.url)
        assertEquals(PutIo.HLS_MIME, playback.mime)
        assertEquals("putio:42", playback.key)
        assertEquals(600_000L, playback.startMs)
    }

    @Test
    fun `music plays as an mp3 stream and other files do not play`() = runTest {
        login.token = "t"
        fake.on("/v2/files/7", """{"file":{"id":7,"name":"song.flac","file_type":"AUDIO"},"status":"OK"}""")
        fake.on("/v2/files/7/start-from", """{"start_from":0,"status":"OK"}""")
        fake.on("/v2/files/8", """{"file":{"id":8,"name":"Shows","file_type":"FOLDER"},"status":"OK"}""")
        fake.on("/v2/account/info", ACCOUNT)
        val putIo = putIo()

        val song = putIo.playback(7)
        val folder = runCatching { putIo.playback(8) }.exceptionOrNull() as PutIoException

        assertEquals(PutIo.MP3_MIME, song.mime)
        assertTrue(song.url.contains("/v2/files/7/stream.mp3"))
        assertNull(song.startMs)
        assertEquals(PutIoException.Reason.NOT_FOUND, folder.reason)
    }

    @Test
    fun `the download token is asked for once per link`() = runTest {
        login.token = "t"
        fake.on("/v2/files/42", """{"file":{"id":42,"name":"a.mkv","file_type":"VIDEO","start_from":5},"status":"OK"}""")
        fake.on("/v2/account/info", ACCOUNT)
        val putIo = putIo()

        putIo.playback(42)
        putIo.playback(42)

        assertEquals(1, fake.paths().count { it == "/v2/account/info" })
    }

    @Test
    fun `watching is reported back in seconds, the end as watched, and a peek not at all`() = runTest {
        login.token = "t"
        val putIo = putIo()

        putIo.noteProgress("putio:42", 754_300, 3_000_000)
        putIo.noteProgress("putio:42", 2_990_000, 3_000_000)
        putIo.noteProgress("putio:42", 9_000, 3_000_000)
        putIo.noteProgress("file:///sdcard/Movies/film.mp4", 754_300, 3_000_000)

        assertEquals(listOf("/v2/files/42/start-from", "/v2/files/42/start-from"), fake.paths())
        assertEquals(listOf("time=754", "time=1"), fake.requests.map { fake.form(it) })
    }

    @Test
    fun `the next episode comes ready to play`() = runTest {
        login.token = "t"
        fake.on("/v2/files/20/next-video", """{"next_video":{"id":21,"name":"S01E02.mkv","parent_id":3},"status":"OK"}""")
        fake.on("/v2/files/21", """{"file":{"id":21,"name":"S01E02.mkv","file_type":"VIDEO"},"status":"OK"}""")
        fake.on("/v2/files/21/start-from", """{"start_from":0,"status":"OK"}""")
        fake.on("/v2/account/info", ACCOUNT)
        val putIo = putIo()

        assertEquals("putio:21", putIo.upNext("putio:20")?.key)
        assertNull(putIo.upNext("putio:21"))
        assertNull(putIo.upNext("file:///x.mp4"))
    }

    @Test
    fun `a link revoked at put io shows as rejected`() = runTest {
        login.token = "t"
        fake.on("/v2/files/list", "{}", HttpStatusCode.Unauthorized)
        val putIo = putIo()

        runCatching { putIo.list(0) }

        assertEquals(PutIoLink.Rejected, putIo.link.value)
    }

    @Test
    fun `guests cannot browse, and only the owner links or unlinks`() = runTest {
        login.token = "t"
        val feature = PutIoFeature(putIo())

        for (action in listOf("list", "search", "play")) {
            assertFalse(action, DeviceRole.GUEST.allows(feature.permission(action)!!))
            assertTrue(action, DeviceRole.HOUSEHOLD.allows(feature.permission(action)!!))
        }
        assertEquals(Permission.READ, feature.permission("status"))
        val forbidden = runCatching { feature.call(household, "unlink", JsonObject(emptyMap())) }.exceptionOrNull() as FeatureException
        assertEquals(ErrorCode.FORBIDDEN, forbidden.code)
        assertEquals("t", login.token)

        feature.call(owner, "unlink", JsonObject(emptyMap()))
        assertNull(login.token)
    }

    @Test
    fun `remotes get files with readable titles, and put io errors as error codes`() = runTest {
        login.token = "t"
        fake.on("/v2/files/list", """{"files":[{"id":11,"name":"Film.2024.mkv","file_type":"VIDEO","screenshot":"https://put.io/s.jpg","start_from":61}],"parent":null,"cursor":null,"status":"OK"}""")
        val feature = PutIoFeature(putIo())

        val answer = feature.call(household, "list", buildJsonObject { put("parent", 0) }).jsonObject
        val file = answer["files"]!!.let { (it as kotlinx.serialization.json.JsonArray)[0].jsonObject }

        assertEquals("Film 2024", file["title"]!!.jsonPrimitive.content)
        assertEquals("video", file["kind"]!!.jsonPrimitive.content)
        assertEquals("61", file["startFrom"]!!.jsonPrimitive.content)

        login.token = null
        val signedOut = runCatching { feature.call(household, "list", JsonObject(emptyMap())) }.exceptionOrNull() as FeatureException
        assertEquals(ErrorCode.FORBIDDEN, signedOut.code)
        val badId = runCatching { feature.call(household, "play", buildJsonObject { put("id", "42") }) }.exceptionOrNull() as FeatureException
        assertEquals(ErrorCode.BAD_REQUEST, badId.code)
    }
}
