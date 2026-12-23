package io.github.imrkhn03.cathode.stick.core

import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** What an app file says about itself. [madeForTv] is true when it declares that it runs on TVs. */
data class ApkFacts(val packageName: String, val versionCode: Long, val signers: Set<String>, val madeForTv: Boolean)

data class InstalledFacts(val versionCode: Long, val signers: Set<String>)

sealed interface TvBuildVerdict {
    data object Install : TvBuildVerdict

    /** The installed app has to be removed first, as Android will not go back a version. */
    data object Replace : TvBuildVerdict

    data class Refuse(val reason: String) : TvBuildVerdict
}

/**
 * Whether a TV build handed over outside the Play Store may be installed. The only proof that such a file
 * comes from the app's real publisher is that it is signed by the same key as the copy the Play Store
 * installed, so without that copy, or with any other key, it is refused.
 */
fun tvBuildVerdict(file: ApkFacts, installed: InstalledFacts?, replace: Boolean): TvBuildVerdict = when {
    installed == null -> TvBuildVerdict.Refuse(
        "Install ${file.packageName} from the Play Store first. Cathode checks the file against it to know it comes from the same publisher",
    )
    file.signers.isEmpty() || file.signers != installed.signers ->
        TvBuildVerdict.Refuse("This file is not signed by the publisher of the installed app, so it was not installed")
    !file.madeForTv -> TvBuildVerdict.Refuse("This file is not a TV build of the app")
    file.versionCode >= installed.versionCode -> TvBuildVerdict.Install
    replace -> TvBuildVerdict.Replace
    else -> TvBuildVerdict.Refuse(
        "This file is an older version than the installed app. Tick \"Replace the installed app\" to remove that one first, which signs you out of it",
    )
}

/** [abis] in the phone's order of preference, as Android names them. */
data class DeviceTraits(val abis: List<String>, val densityDpi: Int, val languages: List<String>)

/**
 * The parts of an app bundle to install on this phone: the app, its features, and of the parts made for one
 * kind of processor, screen or language only those that fit. Parts in folders are another bundle format.
 */
fun bundleParts(names: List<String>, device: DeviceTraits): List<String> {
    val parts = names.filter { PART.matches(it) }
    val qualifiers = parts.mapNotNull(::qualifier)
    val abi = device.abis.map { it.replace('-', '_') }.firstOrNull { it in qualifiers }
    val densities = qualifiers.mapNotNull { name -> DENSITIES[name]?.let { name to it } }
    val density = (densities.filter { it.second >= device.densityDpi }.minByOrNull { it.second } ?: densities.maxByOrNull { it.second })?.first
    return parts.filter { part ->
        val q = qualifier(part) ?: return@filter true
        when {
            q in ABIS -> q == abi
            q in DENSITIES -> q == density
            else -> q.substringBefore('_') in device.languages
        }
    }
}

/** The part of a bundle that is the app itself, which carries its name, version and signature. */
fun bundleBase(names: List<String>): String? {
    val apps = names.filter { PART.matches(it) && qualifier(it) == null }
    return apps.firstOrNull { it == "base.apk" } ?: apps.singleOrNull()
}

/**
 * The files to install from [upload]: the app first, then its other parts, written into [work]. A plain app
 * file is its own only part. Null when [upload] is neither an app nor a bundle of one.
 */
fun unpackTvBuild(upload: File, work: File, device: DeviceTraits, maxBytes: Long): List<File>? = try {
    ZipFile(upload).use { zip ->
        if (zip.getEntry("AndroidManifest.xml") != null) return listOf(upload)
        val names = zip.entries().asSequence().take(MAX_ENTRIES).filterNot { it.isDirectory }.map { it.name }.toList()
        val base = bundleBase(names) ?: return null
        var room = maxBytes
        (listOf(base) + (bundleParts(names, device) - base)).mapIndexed { index, name ->
            File(work, "part$index.apk").also { part ->
                zip.getInputStream(zip.getEntry(name)).use { from ->
                    part.outputStream().use { to ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = from.read(buffer)
                            if (read < 0) break
                            room -= read
                            if (room < 0) throw IOException("the bundle is too large")
                            to.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }
} catch (_: ZipException) {
    null
}

private const val MAX_ENTRIES = 400

private fun qualifier(part: String): String? = CONFIG.matchEntire(part)?.groupValues?.get(1)

private val PART = Regex("""[A-Za-z0-9._-]+\.apk""")
private val CONFIG = Regex("""(?:split_)?config\.([A-Za-z0-9_]+)\.apk""")
private val ABIS = setOf("arm64_v8a", "armeabi_v7a", "armeabi", "x86", "x86_64", "mips", "mips64")
private val DENSITIES = mapOf("ldpi" to 120, "mdpi" to 160, "tvdpi" to 213, "hdpi" to 240, "xhdpi" to 320, "xxhdpi" to 480, "xxxhdpi" to 640)
