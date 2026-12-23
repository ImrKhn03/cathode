package io.github.imrkhn03.cathode.web

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminApiTest {
    private val stage = Stage(WebLimits(passCheckMs = 20, maxAppUploadBytes = 4_096))
    private var cookie = ""
    private var csrf = ""

    @After
    fun stop() = stage.close()

    private fun signIn() {
        assertEquals(200, stage.request("POST", "/admin/api/code").status)
        val reply = stage.request("POST", "/admin/api/signin", """{"code":"${stage.board.code}"}""".encodeToByteArray())
        assertEquals(200, reply.status)
        cookie = reply.header("Set-Cookie")!!.substringBefore(';')
        csrf = reply.json().getValue("csrf").jsonPrimitive.content
    }

    private fun get(path: String) = stage.request("GET", "/admin/api$path", origin = null, headers = mapOf("Cookie" to cookie))

    private fun send(method: String, path: String, body: String? = null, withCsrf: Boolean = true) = stage.request(
        method,
        "/admin/api$path",
        body?.encodeToByteArray(),
        headers = mapOf("Cookie" to cookie) + if (withCsrf) mapOf("X-Cathode-CSRF" to csrf) else emptyMap(),
    )

    private val routes = listOf(
        "GET" to "/session", "POST" to "/signout", "GET" to "/status", "GET" to "/remotes", "DELETE" to "/remotes/r1",
        "GET" to "/passes", "POST" to "/passes", "DELETE" to "/passes/x", "DELETE" to "/passes", "GET" to "/apps",
        "POST" to "/launch", "POST" to "/key", "POST" to "/call", "POST" to "/power", "POST" to "/adapter",
        "GET" to "/backup", "POST" to "/backup", "GET" to "/update", "POST" to "/update/install", "POST" to "/tv-build",
    )

    @Test
    fun `every admin route is refused without a session cookie`() {
        routes.forEach { (method, path) ->
            val body = """{"key":"HOME","action":"reboot","packageName":"com.spotify.music","feature":"echo"}"""
            val reply = stage.request(method, "/admin/api$path", body.encodeToByteArray().takeIf { method == "POST" })
            assertEquals("$method $path", 401, reply.status)
            val forged = stage.request(method, "/admin/api$path", headers = mapOf("Cookie" to "cathode_admin=forged", "X-Cathode-CSRF" to "forged"))
            assertEquals("$method $path", 401, forged.status)
        }
        assertEquals(emptyList<RemoteKey>(), stage.device.keys.toList())
        assertEquals(0, stage.hooks.reboots)
        assertEquals(emptyList<String>(), stage.hooks.revoked.toList())
    }

    @Test
    fun `every state changing admin route is refused without the CSRF header`() {
        signIn()
        val issued = stage.pass()
        routes.filter { it.first != "GET" && it.second != "/signout" }.forEach { (method, path) ->
            assertEquals("$method $path", 403, send(method, path, """{"key":"HOME","action":"reboot"}""", withCsrf = false).status)
            val wrong = stage.request(method, "/admin/api$path", headers = mapOf("Cookie" to cookie, "X-Cathode-CSRF" to "wrong"))
            assertEquals("$method $path", 403, wrong.status)
        }
        assertEquals(403, send("POST", "/signout", withCsrf = false).status)
        assertEquals(emptyList<RemoteKey>(), stage.device.keys.toList())
        assertEquals(0, stage.hooks.reboots)
        assertTrue(stage.passes.isActive(issued.pass.id))
    }

    @Test
    fun `the code signs in once and sets a locked down cookie`() {
        stage.request("POST", "/admin/api/code")
        val code = stage.board.code!!
        val reply = stage.request("POST", "/admin/api/signin", """{"code":"$code"}""".encodeToByteArray())
        val setCookie = reply.header("Set-Cookie")!!
        assertTrue(setCookie, Regex("cathode_admin=[A-Za-z0-9_-]{43}; Path=/admin; HttpOnly; SameSite=Strict").matches(setCookie))
        assertFalse(reply.body.contains(setCookie.substringAfter('=').substringBefore(';')))
        assertEquals(401, stage.request("POST", "/admin/api/signin", """{"code":"$code"}""".encodeToByteArray()).status)
    }

    @Test
    fun `an expired code does not sign in`() {
        stage.request("POST", "/admin/api/code")
        val code = stage.board.code!!
        stage.clock.addAndGet(120_000)
        assertEquals(401, stage.request("POST", "/admin/api/signin", """{"code":"$code"}""".encodeToByteArray()).status)
    }

    @Test
    fun `wrong codes are rate limited`() {
        stage.request("POST", "/admin/api/code")
        val code = stage.board.code!!
        val wrong = if (code == "000000") "000001" else "000000"
        repeat(5) {
            assertEquals(401, stage.request("POST", "/admin/api/signin", """{"code":"$wrong"}""".encodeToByteArray()).status)
        }
        val locked = stage.request("POST", "/admin/api/signin", """{"code":"$code"}""".encodeToByteArray())
        assertEquals(429, locked.status)
        assertEquals("30", locked.header("Retry-After"))
        assertNull(locked.header("Set-Cookie"))
        assertFalse(locked.body.contains(code))
    }

    @Test
    fun `a session ends after thirty idle minutes and on sign out`() {
        signIn()
        stage.clock.addAndGet(29 * 60_000)
        assertEquals(200, get("/status").status)
        stage.clock.addAndGet(29 * 60_000)
        assertEquals(200, get("/status").status)
        assertEquals(200, send("POST", "/signout").status)
        assertEquals(401, get("/status").status)
        signIn()
        stage.clock.addAndGet(30 * 60_000)
        assertEquals(401, get("/status").status)
    }

    @Test
    fun `the owner sees status and sends a key`() {
        signIn()
        val status = get("/status").json()
        assertEquals("OWNER", status.getValue("status").jsonObject.getValue("role").jsonPrimitive.content)
        assertEquals("echo", status.getValue("features").jsonArray.single().jsonPrimitive.content)
        assertEquals(200, send("POST", "/key", """{"key":"HOME"}""").status)
        assertEquals(listOf(RemoteKey.HOME), stage.device.keys.toList())
        assertEquals(400, send("POST", "/key", """{"key":"SELF_DESTRUCT"}""").status)
        assertEquals(400, send("POST", "/key", "not json").status)
    }

    @Test
    fun `the owner lists and launches apps and uses power`() {
        signIn()
        val apps = get("/apps").json().getValue("apps").jsonArray.map { it.jsonObject.getValue("label").jsonPrimitive.content }
        assertEquals(listOf("Netflix", "Spotify"), apps)
        assertEquals(200, send("POST", "/launch", """{"packageName":"com.spotify.music"}""").status)
        assertEquals(404, send("POST", "/launch", """{"packageName":"com.missing"}""").status)
        assertEquals(listOf("com.spotify.music"), stage.device.launched.toList())
        assertEquals(200, send("POST", "/power", """{"action":"standby"}""").status)
        assertEquals(200, send("POST", "/power", """{"action":"reboot"}""").status)
        assertEquals(1, stage.hooks.reboots)
        assertEquals(400, send("POST", "/power", """{"action":"explode"}""").status)
    }

    @Test
    fun `the owner calls a feature action a guest may not`() {
        signIn()
        val reply = send("POST", "/call", """{"feature":"echo","action":"admin","args":{"text":"hi"}}""")
        assertEquals(200, reply.status)
        assertEquals("data", reply.json().getValue("t").jsonPrimitive.content)
        assertEquals("Web admin", reply.json().getValue("data").jsonObject.getValue("from").jsonPrimitive.content)
        assertEquals(404, send("POST", "/call", """{"feature":"echo","action":"nope"}""").status)
        assertEquals(503, send("POST", "/call", """{"feature":"echo","action":"fail"}""").status)
    }

    @Test
    fun `a created pass shows its link once and works for a guest`() {
        signIn()
        val created = send("POST", "/passes", """{"label":"Asha","hours":2}""").json()
        val url = created.getValue("url").jsonPrimitive.content
        val match = Regex("http://127\\.0\\.0\\.1:${stage.port}/#t=([A-Za-z0-9_-]{22})").matchEntire(url)
        val token = checkNotNull(match).groupValues[1]
        val pass = created.getValue("pass").jsonObject
        assertEquals("Asha", pass.getValue("label").jsonPrimitive.content)
        assertEquals((stage.clock.get() + 2 * 3_600_000).toString(), pass.getValue("expiresAtMs").jsonPrimitive.content)
        val listed = get("/passes")
        assertTrue(listed.body.contains("Asha"))
        assertFalse(listed.body.contains(token))
        stage.within {
            stage.guest(token) {
                assertEquals(Reply.Ok, ask(Command.Key(RemoteKey.OK)))
                assertEquals(200, send("DELETE", "/passes/${pass.getValue("id").jsonPrimitive.content}").status)
                assertEquals(4401.toShort(), closeCode())
            }
        }
        assertEquals("[]", get("/passes").body)
    }

    @Test
    fun `revoking every pass leaves none`() {
        signIn()
        stage.pass("one")
        stage.pass("two")
        assertEquals(200, send("DELETE", "/passes").status)
        assertEquals(emptyList<GuestPass>(), stage.passes.active())
    }

    @Test
    fun `paired remotes are listed and revoked through the hooks`() {
        signIn()
        assertTrue(get("/remotes").body.contains("Imran's phone"))
        assertEquals(200, send("DELETE", "/remotes/r1").status)
        assertEquals(422, send("DELETE", "/remotes/unknown").status)
        assertEquals(listOf("r1"), stage.hooks.revoked.toList())
    }

    @Test
    fun `uploads reach the hooks only when well formed`() {
        signIn()
        assertEquals(200, send("POST", "/adapter", """{"package":"com.netflix.mediaclient"}""").status)
        assertEquals(400, send("POST", "/adapter", "[1,2]").status)
        assertEquals(400, send("POST", "/adapter", "{broken").status)
        assertEquals(413, send("POST", "/adapter", "{\"pad\":\"${"x".repeat(300_000)}\"}").status)
        assertEquals(listOf("""{"package":"com.netflix.mediaclient"}"""), stage.hooks.adapters.toList())
        assertEquals(200, send("POST", "/backup", "backup-bytes").status)
        assertEquals(400, send("POST", "/backup", "").status)
        assertEquals(listOf("backup-bytes"), stage.hooks.restored.map { it.decodeToString() })
        assertEquals(200, get("/backup").status)
    }

    @Test
    fun `update check and install go through the hooks`() {
        signIn()
        val update = get("/update").json()
        assertEquals("1.0.0", update.getValue("currentVersion").jsonPrimitive.content)
        assertEquals("1.1.0", update.getValue("offer").jsonObject.getValue("version").jsonPrimitive.content)
        val install = send("POST", "/update/install")
        assertEquals(422, install.status)
        assertEquals("Nothing downloaded", install.json().getValue("message").jsonPrimitive.content)
        assertEquals(1, stage.hooks.installs)
    }

    @Test
    fun `a TV build is handed to the hooks as a file, with whether to replace the app`() {
        signIn()
        val plain = send("POST", "/tv-build", "apk-bytes")
        assertEquals(200, plain.status)
        assertEquals("Installing", plain.json().getValue("message").jsonPrimitive.content)
        assertEquals(200, send("POST", "/tv-build?replace=1", "older-apk").status)
        assertEquals(listOf("apk-bytes" to false, "older-apk" to true), stage.hooks.tvBuilds.toList())
        assertEquals(400, send("POST", "/tv-build", "").status)
        assertEquals(413, send("POST", "/tv-build", "x".repeat(5_000)).status)
        assertEquals(2, stage.hooks.tvBuilds.size)
        assertEquals(emptyList<String>(), stage.hooks.tvBuildFiles.filter { it.exists() }.map { it.name })
    }

    @Test
    fun `every route carries the security headers and no CORS headers`() {
        signIn()
        val replies = listOf("/", "/admin", "/remote.js", "/remote.css", "/admin.js", "/admin.css", "/missing", "/admin/api/status")
            .map { it to stage.request("GET", it, origin = null) } +
            ("signed in status" to get("/status")) +
            ("refused post" to stage.request("POST", "/admin/api/code", origin = "http://evil.example")) +
            ("wrong host" to stage.request("GET", "/", host = "evil.example")) +
            ("sign in" to stage.request("POST", "/admin/api/signin", """{"code":"000000"}""".encodeToByteArray())) +
            ("refused socket" to stage.upgrade("/ws?t=abc"))
        replies.forEach { (what, reply) ->
            val csp = reply.header("Content-Security-Policy").orEmpty()
            assertTrue(what, csp.contains("default-src 'none'") && csp.contains("script-src 'self';") && csp.contains("frame-ancestors 'none'"))
            assertFalse(what, csp.contains("unsafe-inline") || csp.contains("unsafe-eval") || csp.contains("https:") || csp.contains("*"))
            assertEquals(what, "nosniff", reply.header("X-Content-Type-Options"))
            assertEquals(what, "no-referrer", reply.header("Referrer-Policy"))
            assertEquals(what, "DENY", reply.header("X-Frame-Options"))
            assertEquals(what, "no-store", reply.header("Cache-Control"))
            assertEquals(what, emptyList<String>(), reply.headers.keys.filter { it.startsWith("access-control-") })
        }
        assertEquals(listOf(200, 200, 200, 200, 200, 200, 404, 401), replies.take(8).map { it.second.status })
    }

    @Test
    fun `the pages load only their own scripts and styles`() {
        listOf("/" to "/remote.js", "/admin" to "/admin.js").forEach { (page, script) ->
            val html = stage.request("GET", page, origin = null).body
            assertEquals(listOf(script), Regex("<script[^>]*src=\"([^\"]*)\"").findAll(html).map { it.groupValues[1] }.toList())
            assertEquals(1, Regex("<script").findAll(html).count())
            assertFalse(page, Regex("https?://|<style|\\son[a-z]+=|style=").containsMatchIn(html.replace("placeholder=\"https://\"", "")))
        }
        listOf("/remote.js", "/admin.js").forEach {
            val script = stage.request("GET", it, origin = null).body
            assertFalse(it, Regex("innerHTML|outerHTML|insertAdjacentHTML|document\\.write|eval\\(").containsMatchIn(script))
        }
    }

    @Test
    fun `only the listed files are served`() {
        listOf("/WebServer.class", "/..%2f..%2fbuild.gradle.kts", "/index.html/", "/admin/api", "/admin/api/nope").forEach {
            assertEquals(it, 404, stage.request("GET", it, origin = null).status)
        }
    }
}
