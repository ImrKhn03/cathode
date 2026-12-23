package io.github.imrkhn03.cathode.stick.core

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TvBuildTest {
    private val publisher = setOf("3082aa")
    private val installed = InstalledFacts(versionCode = 900, signers = publisher)
    private val file = ApkFacts("com.crunchyroll.crunchyroid", versionCode = 950, signers = publisher, madeForTv = true)

    private fun refusal(file: ApkFacts, installed: InstalledFacts?, replace: Boolean = false): String =
        (tvBuildVerdict(file, installed, replace) as TvBuildVerdict.Refuse).reason

    @Test
    fun `a newer TV build from the same publisher installs over the app`() {
        assertEquals(TvBuildVerdict.Install, tvBuildVerdict(file, installed, replace = false))
        assertEquals(TvBuildVerdict.Install, tvBuildVerdict(file.copy(versionCode = 900), installed, replace = true))
    }

    @Test
    fun `a file signed by anyone else is refused, whatever else is asked`() {
        val forged = file.copy(signers = setOf("3082bb"))
        assertTrue("publisher" in refusal(forged, installed))
        assertTrue("publisher" in refusal(forged, installed, replace = true))
        assertTrue("publisher" in refusal(file.copy(signers = emptySet()), installed.copy(signers = emptySet())))
        assertTrue("publisher" in refusal(file.copy(signers = publisher + "3082bb"), installed))
    }

    @Test
    fun `without the app installed there is nothing to check the file against`() {
        assertTrue("com.crunchyroll.crunchyroid" in refusal(file, installed = null))
        assertTrue("first" in refusal(file, installed = null, replace = true))
    }

    @Test
    fun `a phone build is not a TV build`() {
        assertTrue("TV build" in refusal(file.copy(madeForTv = false), installed))
    }

    @Test
    fun `an older TV build replaces the app only when that was asked for`() {
        val older = file.copy(versionCode = 400)
        assertTrue("older" in refusal(older, installed))
        assertEquals(TvBuildVerdict.Replace, tvBuildVerdict(older, installed, replace = true))
    }

    private val phone = DeviceTraits(abis = listOf("arm64-v8a", "armeabi-v7a"), densityDpi = 420, languages = listOf("en", "hi"))

    @Test
    fun `a bundle gives its app and only the parts this phone needs`() {
        val names = listOf(
            "base.apk", "split_config.arm64_v8a.apk", "split_config.armeabi_v7a.apk", "split_config.x86_64.apk",
            "split_config.xhdpi.apk", "split_config.xxhdpi.apk", "split_config.tvdpi.apk",
            "split_config.en.apk", "split_config.fr.apk", "split_config.hi.apk", "icon.png", "info.json",
        )
        assertEquals(
            listOf("base.apk", "split_config.arm64_v8a.apk", "split_config.xxhdpi.apk", "split_config.en.apk", "split_config.hi.apk"),
            bundleParts(names, phone),
        )
        assertEquals("base.apk", bundleBase(names))
    }

    @Test
    fun `the other bundle naming is read the same way`() {
        val names = listOf("com.example.tv.apk", "config.armeabi_v7a.apk", "config.xxxhdpi.apk", "config.mdpi.apk", "config.de.apk")
        assertEquals(listOf("com.example.tv.apk", "config.armeabi_v7a.apk", "config.xxxhdpi.apk"), bundleParts(names, phone))
        assertEquals("com.example.tv.apk", bundleBase(names))
    }

    @Test
    fun `with no dense enough pictures the densest there is are taken`() {
        val names = listOf("base.apk", "split_config.mdpi.apk", "split_config.hdpi.apk")
        assertEquals(listOf("base.apk", "split_config.hdpi.apk"), bundleParts(names, phone))
    }

    @Test
    fun `feature parts stay, and parts in folders or with odd names are left out`() {
        val names = listOf("base.apk", "split_player.apk", "split_config.arm64_v8a.apk", "standalones/full.apk", "../evil.apk", "notes.txt")
        assertEquals(listOf("base.apk", "split_player.apk", "split_config.arm64_v8a.apk"), bundleParts(names, phone))
    }

    @get:Rule
    val folder = TemporaryFolder()

    private fun zip(vararg entries: Pair<String, String>): File = folder.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { out ->
            entries.forEach { (name, text) ->
                out.putNextEntry(ZipEntry(name))
                out.write(text.encodeToByteArray())
                out.closeEntry()
            }
        }
    }

    @Test
    fun `a plain app file is its own only part`() {
        val apk = zip("AndroidManifest.xml" to "manifest", "classes.dex" to "code")
        assertEquals(listOf(apk), unpackTvBuild(apk, folder.newFolder(), phone, maxBytes = 1_000))
    }

    @Test
    fun `a bundle is unpacked app first, with only the parts this phone needs`() {
        val bundle = zip(
            "split_config.arm64_v8a.apk" to "arm64", "split_config.x86.apk" to "x86", "base.apk" to "the app", "split_config.fr.apk" to "fr",
        )
        val parts = unpackTvBuild(bundle, folder.newFolder(), phone, maxBytes = 1_000)!!
        assertEquals(listOf("the app", "arm64"), parts.map { it.readText() })
    }

    @Test
    fun `what is neither an app nor a bundle of one is turned away`() {
        assertNull(unpackTvBuild(folder.newFile().apply { writeText("not a zip") }, folder.newFolder(), phone, maxBytes = 1_000))
        assertNull(unpackTvBuild(zip("readme.txt" to "hello"), folder.newFolder(), phone, maxBytes = 1_000))
        assertNull(unpackTvBuild(zip("one.apk" to "1", "two.apk" to "2"), folder.newFolder(), phone, maxBytes = 1_000))
    }

    @Test
    fun `a bundle that unpacks to more than is allowed is stopped`() {
        val bundle = zip("base.apk" to "x".repeat(600), "split_config.arm64_v8a.apk" to "y".repeat(600))
        assertThrows(IOException::class.java) { unpackTvBuild(bundle, folder.newFolder(), phone, maxBytes = 1_000) }
    }

    @Test
    fun `a bundle with no clear app part has no base`() {
        assertNull(bundleBase(listOf("one.apk", "two.apk", "config.en.apk")))
        assertNull(bundleBase(listOf("config.en.apk")))
        assertEquals("base.apk", bundleBase(listOf("base.apk", "split_player.apk")))
    }
}
