package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.StickMode
import io.github.imrkhn03.cathode.protocol.StickStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.CopyOnWriteArrayList

class FakeDevice : StickDevice {
    override val textFields = MutableSharedFlow<Event.TextField>(extraBufferCapacity = 8)
    override val statusChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    var volume = 7
    val keys = CopyOnWriteArrayList<RemoteKey>()
    val typed = CopyOnWriteArrayList<String>()
    val launched = CopyOnWriteArrayList<String>()
    var working = true
    var screenOn = true
    val powers = CopyOnWriteArrayList<PowerAction>()
    val installed = listOf(
        AppEntry("com.netflix.mediaclient", "Netflix", AppCategory.STREAMING),
        AppEntry("com.spotify.music", "Spotify", AppCategory.MUSIC),
    )

    val longKeys = mutableListOf<RemoteKey>()

    override suspend fun key(key: RemoteKey, long: Boolean): Boolean =
        working.also { if (it) (if (long) longKeys else keys) += key }
    override suspend fun text(text: String): Boolean = working.also { if (it) typed += text }
    override suspend fun edit(action: EditAction): Boolean = working
    override suspend fun launch(packageName: String): Boolean =
        installed.any { it.packageName == packageName }.also { if (it) launched += packageName }
    override suspend fun power(action: PowerAction): Boolean = working.also { if (it) powers += action }
    override suspend fun apps(): List<AppEntry> = installed
    override suspend fun iconPngBase64(packageName: String): String? =
        "iVBORw0KGgo=".takeIf { installed.any { it.packageName == packageName } }
    override fun status(role: DeviceRole) = StickStatus(
        id = "stick-1",
        name = "Living room",
        mode = StickMode.TV,
        screenOn = screenOn,
        volume = volume,
        volumeMax = 15,
        muted = false,
        role = role.name,
    )

    override val nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val pointerMoves = CopyOnWriteArrayList<Pair<Float, Float>>()
    val taps = CopyOnWriteArrayList<Pair<Float, Float>>()
    val opened = CopyOnWriteArrayList<String>()
    var seekedTo: Long? = null

    override fun currentNowPlaying(): NowPlaying? = nowPlaying.value
    override suspend fun artwork(): Reply.Art? = nowPlaying.value?.artId?.let { Reply.Art(it, "/9j/4AAQ") }
    override suspend fun seek(positionMs: Long): Boolean = (nowPlaying.value != null).also { if (it) seekedTo = positionMs }
    override suspend fun seekBy(deltaMs: Long): Boolean = nowPlaying.value != null
    override suspend fun speed(rate: Float): Boolean = nowPlaying.value != null
    override suspend fun pointer(dx: Float, dy: Float): Boolean = working.also { if (it) pointerMoves += dx to dy }
    override suspend fun click(long: Boolean): Boolean = working
    override suspend fun scroll(dx: Float, dy: Float): Boolean = working
    override suspend fun tapAt(x: Float, y: Float, long: Boolean): Boolean = working.also { if (it) taps += x to y }
    override suspend fun swipeAt(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Int): Boolean = working
    override suspend fun preview(maxWidth: Int): Reply.Frame? = Reply.Frame("/9j/4AAQ", maxWidth, maxWidth * 9 / 16).takeIf { working }
    override suspend fun open(uri: String, mime: String?, title: String?): Boolean = working.also { if (it) opened += uri }
}
