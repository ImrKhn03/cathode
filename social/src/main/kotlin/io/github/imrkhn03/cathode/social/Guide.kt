package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.BlobStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

enum class ChannelSource { PLAYLIST, YOUTUBE }

data class Channel(
    val number: Int,
    val name: String,
    val url: String,
    val source: ChannelSource,
    val logo: String? = null,
    val group: String? = null,
    val tvgId: String? = null,
)

@Serializable
data class YouTubeChannel(val number: Int, val name: String, val url: String)

/**
 * The numbers the user gave to YouTube streams are kept first. A playlist channel keeps its own number
 * when it has one and nobody earlier holds it. Every other channel takes the lowest free number in
 * playlist order.
 */
fun numberChannels(playlist: List<PlaylistEntry>, youTube: List<YouTubeChannel> = emptyList()): List<Channel> {
    val taken = youTube.mapTo(mutableSetOf()) { it.number }
    val kept = playlist.map { entry -> entry.chno?.takeIf { taken.add(it) } }
    val free = generateSequence(1) { it + 1 }.filter { it !in taken }.iterator()
    val fromPlaylist = playlist.mapIndexed { index, entry ->
        Channel(kept[index] ?: free.next(), entry.name, entry.url, ChannelSource.PLAYLIST, entry.logo, entry.group, entry.tvgId)
    }
    val fromYouTube = youTube.map { Channel(it.number, it.name, it.url, ChannelSource.YOUTUBE) }
    return (fromPlaylist + fromYouTube).sortedBy { it.number }
}

/** Channels are remembered by stream address, so favourites survive a playlist that renumbers itself. */
@Serializable
data class GuideState(
    val playlist: List<PlaylistEntry> = emptyList(),
    val youTube: List<YouTubeChannel> = emptyList(),
    val favourites: Set<String> = emptySet(),
    val current: String? = null,
    val previous: String? = null,
) {
    @Transient
    val channels: List<Channel> = numberChannels(playlist, youTube)

    val currentChannel: Channel? get() = channels.firstOrNull { it.url == current }

    val previousChannel: Channel? get() = channels.firstOrNull { it.url == previous }

    val favouriteChannels: List<Channel> get() = channels.filter { it.url in favourites }

    fun channel(number: Int): Channel? = channels.firstOrNull { it.number == number }

    fun up(): Channel? = step(1)

    fun down(): Channel? = step(-1)

    fun tuned(channel: Channel): GuideState =
        if (channel.url == current) this else copy(current = channel.url, previous = current)

    fun favourite(channel: Channel, on: Boolean): GuideState =
        copy(favourites = if (on) favourites + channel.url else favourites - channel.url)

    fun withYouTube(mapped: YouTubeChannel): GuideState =
        copy(youTube = youTube.filterNot { it.number == mapped.number || it.url == mapped.url } + mapped)

    fun withoutYouTube(number: Int): GuideState = copy(youTube = youTube.filterNot { it.number == number })

    private fun step(by: Int): Channel? {
        if (channels.isEmpty()) return null
        val at = channels.indexOfFirst { it.url == current }
        return when {
            at >= 0 -> channels[(at + by).mod(channels.size)]
            by > 0 -> channels.first()
            else -> channels.last()
        }
    }
}

fun interface ChannelTuner {
    /** False when the stream could not be started. */
    suspend fun tune(channel: Channel): Boolean
}

sealed interface TuneResult {
    data class Tuned(val channel: Channel) : TuneResult

    data object NoSuchChannel : TuneResult

    data object TunerFailed : TuneResult
}

class ChannelGuide(private val store: BlobStore, private val tuner: ChannelTuner) {
    private val mutex = Mutex()
    private val guide = MutableStateFlow(load())

    val state: StateFlow<GuideState> get() = guide

    /** A playlist with no usable channel leaves the guide as it was. */
    suspend fun importPlaylist(text: String): ParsedPlaylist = mutex.withLock {
        val parsed = parsePlaylist(text)
        if (parsed.entries.isNotEmpty()) save(guide.value.copy(playlist = parsed.entries))
        parsed
    }

    suspend fun tune(number: Int): TuneResult = mutex.withLock { tuneTo(guide.value.channel(number)) }

    suspend fun up(): TuneResult = mutex.withLock { tuneTo(guide.value.up()) }

    suspend fun down(): TuneResult = mutex.withLock { tuneTo(guide.value.down()) }

    suspend fun last(): TuneResult = mutex.withLock { tuneTo(guide.value.previousChannel) }

    suspend fun setFavourite(number: Int, on: Boolean): Channel? = mutex.withLock {
        guide.value.channel(number)?.also { save(guide.value.favourite(it, on)) }
    }

    /** Null when [link] is not a YouTube address or [number] is not a channel number. */
    suspend fun mapYouTube(number: Int, name: String, link: String): Channel? = mutex.withLock {
        val parsed = WebLink.parse(link)?.takeIf { it.youTube && number in CHANNEL_NUMBERS } ?: return@withLock null
        save(guide.value.withYouTube(YouTubeChannel(number, name, parsed.url)))
        guide.value.channel(number)
    }

    suspend fun unmapYouTube(number: Int): Boolean = mutex.withLock {
        val mapped = guide.value.youTube.any { it.number == number }
        if (mapped) save(guide.value.withoutYouTube(number))
        mapped
    }

    private suspend fun tuneTo(channel: Channel?): TuneResult {
        channel ?: return TuneResult.NoSuchChannel
        if (!tuner.tune(channel)) return TuneResult.TunerFailed
        save(guide.value.tuned(channel))
        return TuneResult.Tuned(channel)
    }

    private fun save(next: GuideState) {
        if (next == guide.value) return
        store.write(SocialJson.encodeToString(GuideState.serializer(), next).encodeToByteArray())
        guide.value = next
    }

    private fun load(): GuideState {
        val bytes = store.read() ?: return GuideState()
        return try {
            SocialJson.decodeFromString(GuideState.serializer(), bytes.decodeToString())
        } catch (_: IllegalArgumentException) {
            GuideState()
        }
    }
}
