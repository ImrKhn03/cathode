package io.github.imrkhn03.cathode.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    private val hash = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
    private val base = "https://github.com/imrkhn03/cathode/releases/download"

    private fun release(
        tag: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        body: String = "Notes",
        assets: String = """{"name":"cathode.apk","browser_download_url":"$base/$tag/cathode.apk","size":1234}""",
    ) = """{"tag_name":"$tag","prerelease":$prerelease,"draft":$draft,"body":${quoted(body)},"assets":[$assets],"id":7}"""

    private fun quoted(text: String) = "\"" + text.replace("\n", "\\n") + "\""

    private fun offer(current: String, vararg releases: String, allowPrerelease: Boolean = false) =
        Updates.newest(Updates.parseReleases(releases.joinToString(",", "[", "]")), current, allowPrerelease)

    @Test
    fun `versions order by number, not by text`() {
        val ordered = listOf("1.2.3-alpha", "1.2.3-beta1", "1.2.3-beta2", "1.2.3-beta10", "1.2.3-rc.1", "1.2.3", "v1.2.10", "1.10.0", "2.0")
        val parsed = ordered.map { checkNotNull(Version.parse(it)) }
        assertEquals(parsed, parsed.shuffled().sorted())
        assertEquals(0, Version.parse("v1.2.3")!!.compareTo(Version.parse("1.2.3")!!))
        assertEquals(Version(2, 0, 0), Version.parse("2.0"))
        assertEquals(Version(1, 2, 3, listOf("beta1")), Version.parse("v1.2.3-beta1+build.5"))
    }

    @Test
    fun `malformed tags are not versions`() {
        listOf("", "nightly", "v", "1", "1.x", "1.2.3.4", "v1.2.3-", "1.2.3 beta", "release-1.2.3", "99999999999.0.0").forEach {
            assertNull(it, Version.parse(it))
        }
    }

    @Test
    fun `the release API shape is read`() {
        val releases = Updates.parseReleases("[${release("v1.4.0", body = "Faster")}]")
        assertEquals(
            listOf(Release(Version(1, 4, 0), false, "Faster", listOf(ReleaseAsset("cathode.apk", "$base/v1.4.0/cathode.apk", 1234)))),
            releases,
        )
    }

    @Test
    fun `unreadable input gives no releases and one bad entry does not hide the rest`() {
        assertEquals(emptyList<Release>(), Updates.parseReleases("not json"))
        assertEquals(emptyList<Release>(), Updates.parseReleases("""{"message":"rate limited"}"""))
        val mixed = Updates.parseReleases("""[{"name":"no tag"},${release("nightly")},${release("v1.1.0")},7]""")
        assertEquals(listOf(Version(1, 1, 0)), mixed.map { it.version })
    }

    @Test
    fun `the newest release above the installed one is offered`() {
        val found = offer("1.2.3", release("v1.2.4"), release("v1.10.0", body = "Big"), release("v1.9.9"), release("v1.2.3"))
        assertEquals(
            UpdateOffer("1.10.0", "cathode.apk", "$base/v1.10.0/cathode.apk", 1234, false, "Big"),
            found,
        )
    }

    @Test
    fun `nothing is offered when up to date, ahead, or the installed version is unreadable`() {
        assertNull(offer("1.2.3", release("v1.2.3"), release("v1.0.0")))
        assertNull(offer("2.0.0", release("v1.9.0")))
        assertNull(offer("dev", release("v1.9.0")))
    }

    @Test
    fun `drafts are never offered and pre-releases only when asked for`() {
        val releases = arrayOf(
            release("v3.0.0", draft = true),
            release("v2.0.0-beta1"),
            release("v1.9.0", prerelease = true),
            release("v1.5.0"),
        )
        assertEquals("1.5.0", offer("1.0.0", *releases)?.version)
        val beta = offer("1.0.0", *releases, allowPrerelease = true)
        assertEquals("2.0.0-beta1", beta?.version)
        assertEquals(true, beta?.prerelease)
    }

    @Test
    fun `the final release is newer than its own beta`() {
        assertEquals("1.2.3", offer("1.2.3-beta2", release("v1.2.3"))?.version)
        assertNull(offer("1.2.3", release("v1.2.3-beta2"), allowPrerelease = true))
    }

    @Test
    fun `only an apk on a GitHub https host is offered`() {
        fun apk(url: String) = """{"name":"cathode.apk","browser_download_url":"$url","size":1}"""
        val refused = listOf(
            "http://github.com/imrkhn03/cathode/releases/download/v2/cathode.apk",
            "https://evil.example/cathode.apk",
            "https://github.com.evil.example/cathode.apk",
            "https://github.com@evil.example/cathode.apk",
            "https://evilgithub.com/cathode.apk",
            "https://github.com:8443/cathode.apk",
            "ftp://github.com/cathode.apk",
            "not a url",
        )
        refused.forEach {
            assertFalse(it, Updates.isTrustedDownload(it))
            assertNull(it, offer("1.0.0", release("v2.0.0", assets = apk(it))))
        }
        assertTrue(Updates.isTrustedDownload("https://objects.githubusercontent.com/x/cathode.apk"))
        val notes = """{"name":"notes.txt","browser_download_url":"$base/v2.0.0/notes.txt","size":1}"""
        assertNull(offer("1.0.0", release("v2.0.0", assets = notes)))
    }

    @Test
    fun `the TV takes the TV apk when a release also carries the remote app`() {
        val remote = hash.replace('9', '1')
        val assets = """{"name":"cathode-remote-2.0.0.apk","browser_download_url":"$base/v2.0.0/cathode-remote-2.0.0.apk","size":5},""" +
            """{"name":"cathode-tv-2.0.0.apk","browser_download_url":"$base/v2.0.0/cathode-tv-2.0.0.apk","size":9}"""
        val notes = "$remote  cathode-remote-2.0.0.apk\n$hash  cathode-tv-2.0.0.apk"
        val chosen = offer("1.0.0", release("v2.0.0", body = notes, assets = assets))!!
        assertEquals("cathode-tv-2.0.0.apk", chosen.apkName)
        assertEquals(hash, chosen.sha256)
        val remoteOnly = """{"name":"cathode-remote-2.0.0.apk","browser_download_url":"$base/v2.0.0/cathode-remote-2.0.0.apk","size":5}"""
        assertNull("a release with only the remote app has nothing for the TV", offer("1.0.0", release("v2.0.0", assets = remoteOnly)))
    }

    @Test
    fun `a release without a usable apk falls back to the next newest`() {
        assertEquals("1.5.0", offer("1.0.0", release("v2.0.0", assets = ""), release("v1.5.0"))?.version)
    }

    @Test
    fun `the expected hash comes from the release notes`() {
        assertEquals(hash, offer("1.0.0", release("v2.0.0", body = "Fixes\nSHA-256: ${hash.uppercase()}"))?.sha256)
        val twoFiles = "${"a".repeat(64)}  other.zip\n$hash  cathode.apk"
        assertEquals(hash, offer("1.0.0", release("v2.0.0", body = twoFiles))?.sha256)
        val unclear = "${"a".repeat(64)}\n$hash"
        assertNull(offer("1.0.0", release("v2.0.0", body = unclear))?.sha256)
        assertNull(offer("1.0.0", release("v2.0.0", body = "no hash, only ${"a".repeat(63)}"))?.sha256)
    }

    @Test
    fun `a sha256 asset is pointed to when the notes carry no hash`() {
        val assets = """{"name":"cathode.apk","browser_download_url":"$base/v2.0.0/cathode.apk","size":9},""" +
            """{"name":"cathode.apk.sha256","browser_download_url":"$base/v2.0.0/cathode.apk.sha256","size":80}"""
        val found = offer("1.0.0", release("v2.0.0", assets = assets))
        assertNull(found?.sha256)
        assertEquals("$base/v2.0.0/cathode.apk.sha256", found?.sha256Url)
        assertEquals(hash, Updates.sha256From("$hash  cathode.apk\n", "cathode.apk"))
        assertEquals(hash, Updates.sha256From(hash, "cathode.apk"))
        assertNull(Updates.sha256From("", "cathode.apk"))
    }
}
