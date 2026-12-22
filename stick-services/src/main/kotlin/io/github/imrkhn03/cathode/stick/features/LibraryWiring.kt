package io.github.imrkhn03.cathode.stick.features

import io.github.imrkhn03.cathode.library.ChannelSearchSource
import io.github.imrkhn03.cathode.library.Library
import io.github.imrkhn03.cathode.library.LibraryStores
import io.github.imrkhn03.cathode.library.LiveChannel
import io.github.imrkhn03.cathode.library.LocalMedia
import io.github.imrkhn03.cathode.library.LocalMediaKind
import io.github.imrkhn03.cathode.library.LocalMediaSearchSource
import io.github.imrkhn03.cathode.library.AppSearchSource
import io.github.imrkhn03.cathode.library.SearchResult
import io.github.imrkhn03.cathode.library.SearchSource
import io.github.imrkhn03.cathode.library.SettingsPage
import io.github.imrkhn03.cathode.library.SettingsSearchSource
import io.github.imrkhn03.cathode.library.TmdbAuth
import io.github.imrkhn03.cathode.library.TmdbTitleSource
import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.putio.PutIo
import io.github.imrkhn03.cathode.putio.PutIoException
import io.github.imrkhn03.cathode.putio.PutIoKind
import io.github.imrkhn03.cathode.putio.PutIoLink
import io.github.imrkhn03.cathode.putio.putIoKey
import io.github.imrkhn03.cathode.putio.putIoTitle
import io.github.imrkhn03.cathode.social.ChannelGuide
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.KeyName
import io.github.imrkhn03.cathode.stick.media.LocalMediaFinder

/** The settings pages the TV shows, so search can open one; the TV fills this in when it starts. */
class SettingsDirectory {
    @Volatile
    var pages: List<SettingsPage> = emptyList()
}

internal class LibraryParts(
    val runtime: StickRuntime,
    val blobs: Blobs,
    val keys: Keys,
    val net: Net,
    val putIo: PutIo,
    val guide: ChannelGuide,
    val media: LocalMediaFinder,
    val settingsPages: SettingsDirectory,
    val backedUp: Map<String, BlobStore>,
)

internal fun stickLibrary(parts: LibraryParts): Library = with(parts) {
    Library(
        stores = LibraryStores(
            profiles = blobs.own("profiles"),
            watchlists = blobs.own("watchlists"),
            history = blobs.own("history"),
            layouts = blobs.own("layouts"),
        ),
        titles = TmdbTitleSource(net.client, auth = { keys[KeyName.TMDB_KEY]?.let(TmdbAuth::parse) }),
        searchSources = listOf(
            AppSearchSource { runtime.apps.apps.value.filter { it.packageName != runtime.ownPackage } },
            object : SearchSource {
                override val name = "settings"

                override suspend fun search(query: String): List<SearchResult> = SettingsSearchSource(settingsPages.pages).search(query)
            },
            ChannelSearchSource { guide.state.value.channels.map { LiveChannel("${it.number}", it.name, it.number) } },
            LocalMediaSearchSource(media::find),
            PutIoSearchSource(putIo),
        ),
        settings = backedUp,
    )
}

/** put.io films and music as search results. Searching asks nothing of put.io until it is linked. */
private class PutIoSearchSource(private val putIo: PutIo) : SearchSource {
    override val name = "putio"

    override suspend fun search(query: String): List<SearchResult> {
        if (putIo.link.value !is PutIoLink.Linked) return emptyList()
        val found = try {
            putIo.search(query)
        } catch (_: PutIoException) {
            return emptyList()
        }
        return found.mapNotNull { file ->
            val kind = when (file.kind) {
                PutIoKind.VIDEO -> LocalMediaKind.VIDEO
                PutIoKind.AUDIO -> LocalMediaKind.AUDIO
                else -> return@mapNotNull null
            }
            SearchResult.Media(LocalMedia(putIoKey(file.id), putIoTitle(file.name, file.kind), kind))
        }
    }
}
