package io.github.imrkhn03.cathode.web

import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/** `1.2.3`, `v1.2.3` and `1.2.3-beta1`. A version with a pre-release part sorts before the same version without one. */
data class Version(val major: Int, val minor: Int, val patch: Int, val pre: List<String> = emptyList()) : Comparable<Version> {
    val isPrerelease: Boolean get() = pre.isNotEmpty()

    override fun compareTo(other: Version): Int {
        compareValuesBy(this, other, Version::major, Version::minor, Version::patch).let { if (it != 0) return it }
        if (pre.isEmpty() || other.pre.isEmpty()) return other.pre.size.compareTo(pre.size).coerceIn(-1, 1)
        for ((mine, theirs) in pre.zip(other.pre)) {
            compareParts(mine, theirs).let { if (it != 0) return it }
        }
        return pre.size.compareTo(other.pre.size)
    }

    override fun toString(): String = "$major.$minor.$patch" + if (pre.isEmpty()) "" else "-" + pre.joinToString(".")

    companion object {
        private val SHAPE = Regex("""[vV]?(\d{1,9})\.(\d{1,9})(?:\.(\d{1,9}))?(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z.-]+)?""")
        private val WORD_AND_NUMBER = Regex("""(.*?)(\d{1,18})""")

        fun parse(text: String): Version? {
            val match = SHAPE.matchEntire(text.trim()) ?: return null
            val (major, minor, patch, pre) = match.destructured
            return Version(major.toInt(), minor.toInt(), patch.ifEmpty { "0" }.toInt(), pre.split('.').filter { it.isNotEmpty() })
        }

        /** Numbers sort below words as semver says, and `beta2` sorts below `beta10`, which is what a tag author means. */
        private fun compareParts(a: String, b: String): Int {
            val (wordA, numberA) = split(a)
            val (wordB, numberB) = split(b)
            if (wordA.isEmpty() != wordB.isEmpty()) return if (wordA.isEmpty()) -1 else 1
            wordA.compareTo(wordB).let { if (it != 0) return it }
            return numberA.compareTo(numberB)
        }

        private fun split(part: String): Pair<String, Long> {
            val match = WORD_AND_NUMBER.matchEntire(part) ?: return part to -1L
            return match.groupValues[1] to match.groupValues[2].toLong()
        }
    }
}

data class ReleaseAsset(val name: String, val url: String, val size: Long)

data class Release(
    val version: Version,
    val prerelease: Boolean,
    val notes: String,
    val assets: List<ReleaseAsset>,
)

@Serializable
data class UpdateOffer(
    val version: String,
    val apkName: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val prerelease: Boolean,
    val notes: String,
    /** Lower-case hex, when the release notes carry it. */
    val sha256: String? = null,
    /** A `.sha256` file to fetch and hand to [Updates.sha256From] when the notes carry no hash. */
    val sha256Url: String? = null,
)

object Updates {
    private val json = Json { ignoreUnknownKeys = true }
    private val HEX = Regex("""(?<![0-9A-Fa-f])[0-9A-Fa-f]{64}(?![0-9A-Fa-f])""")

    /** Drafts and releases whose tag is not a version are left out. Unreadable JSON gives an empty list, and one unreadable release does not hide the others. */
    fun parseReleases(text: String): List<Release> {
        val wire = try {
            (json.parseToJsonElement(text) as? JsonArray).orEmpty().mapNotNull {
                try {
                    json.decodeFromJsonElement(WireRelease.serializer(), it)
                } catch (_: SerializationException) {
                    null
                }
            }
        } catch (_: SerializationException) {
            return emptyList()
        }
        return wire.filterNot { it.draft }.mapNotNull { release ->
            val version = Version.parse(release.tag) ?: return@mapNotNull null
            Release(
                version = version,
                prerelease = release.prerelease || version.isPrerelease,
                notes = release.body.orEmpty(),
                assets = release.assets.map { ReleaseAsset(it.name, it.url, it.size) },
            )
        }
    }

    /** The newest release above [currentVersion] that has an APK on a GitHub download host. */
    fun newest(releases: List<Release>, currentVersion: String, allowPrerelease: Boolean = false): UpdateOffer? {
        val current = Version.parse(currentVersion) ?: return null
        return releases
            .filter { it.version > current && (allowPrerelease || !it.prerelease) }
            .sortedByDescending { it.version }
            .firstNotNullOfOrNull(::offer)
    }

    fun isTrustedDownload(url: String): Boolean {
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return false
        }
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme == "https" && uri.userInfo == null && uri.port == -1 &&
            (host == "github.com" || host.endsWith(".github.com") || host.endsWith(".githubusercontent.com"))
    }

    /** Reads `<hash>`, `<hash>  file.apk` or a notes line naming [apkName]. Null unless exactly one hash can be meant. */
    fun sha256From(text: String, apkName: String): String? {
        val named = text.lineSequence().filter { apkName in it }.flatMap { HEX.findAll(it) }.map { it.value.lowercase() }.toSet()
        if (named.size == 1) return named.single()
        if (named.size > 1) return null
        return HEX.findAll(text).map { it.value.lowercase() }.toSet().singleOrNull()
    }

    /** A release also carries the remote-only app, which must never be installed over the TV. */
    private fun isTvApk(name: String): Boolean =
        name.endsWith(".apk", ignoreCase = true) && !name.contains("-remote", ignoreCase = true)

    private fun offer(release: Release): UpdateOffer? {
        val apk = release.assets.firstOrNull { isTvApk(it.name) && isTrustedDownload(it.url) } ?: return null
        val sha256 = sha256From(release.notes, apk.name)
        return UpdateOffer(
            version = release.version.toString(),
            apkName = apk.name,
            apkUrl = apk.url,
            sizeBytes = apk.size,
            prerelease = release.prerelease,
            notes = release.notes,
            sha256 = sha256,
            sha256Url = release.assets
                .firstOrNull { it.name.equals(apk.name + ".sha256", ignoreCase = true) && isTrustedDownload(it.url) }
                ?.url
                .takeIf { sha256 == null },
        )
    }

    @Serializable
    private data class WireRelease(
        @SerialName("tag_name") val tag: String,
        val prerelease: Boolean = false,
        val draft: Boolean = false,
        val body: String? = null,
        val assets: List<WireAsset> = emptyList(),
    )

    @Serializable
    private data class WireAsset(
        val name: String,
        @SerialName("browser_download_url") val url: String,
        val size: Long = 0,
    )
}
