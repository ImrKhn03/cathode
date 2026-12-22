package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.StickStatus
import kotlinx.coroutines.flow.Flow

/** Everything a remote can ask the stick to do. `false` means the stick could not do it right now. */
interface StickDevice {
    val textFields: Flow<Event.TextField>

    /** Emits whenever [status] would now return something different. */
    val statusChanges: Flow<Unit>

    suspend fun key(key: RemoteKey, long: Boolean = false): Boolean
    suspend fun text(text: String): Boolean
    suspend fun edit(action: EditAction): Boolean
    suspend fun launch(packageName: String): Boolean
    suspend fun power(action: PowerAction): Boolean
    suspend fun apps(): List<AppEntry>
    suspend fun iconPngBase64(packageName: String): String?
    fun status(role: DeviceRole): StickStatus

    val nowPlaying: Flow<NowPlaying?>
    fun currentNowPlaying(): NowPlaying?
    suspend fun artwork(): Reply.Art?
    suspend fun seek(positionMs: Long): Boolean
    suspend fun seekBy(deltaMs: Long): Boolean
    suspend fun speed(rate: Float): Boolean

    suspend fun pointer(dx: Float, dy: Float): Boolean
    suspend fun click(long: Boolean): Boolean
    suspend fun scroll(dx: Float, dy: Float): Boolean
    suspend fun tapAt(x: Float, y: Float, long: Boolean): Boolean
    suspend fun swipeAt(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Int): Boolean
    suspend fun preview(maxWidth: Int): Reply.Frame?

    suspend fun open(uri: String, mime: String?, title: String?): Boolean
}
