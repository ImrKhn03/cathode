package io.github.imrkhn03.cathode.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

const val PROTOCOL_VERSION = 1
const val LINK_PATH = "/link"
const val DEFAULT_PORT = 47126
const val SERVICE_TYPE = "_cathode._tcp"

@Serializable
enum class RemoteKey {
    DPAD_UP,
    DPAD_DOWN,
    DPAD_LEFT,
    DPAD_RIGHT,
    OK,
    BACK,
    HOME,
    RECENTS,
    PLAY_PAUSE,
    REWIND,
    FAST_FORWARD,
    NEXT,
    PREVIOUS,
    VOLUME_UP,
    VOLUME_DOWN,
    MUTE,
    MENU,
    CHANNEL_UP,
    CHANNEL_DOWN,
    NUM_0,
    NUM_1,
    NUM_2,
    NUM_3,
    NUM_4,
    NUM_5,
    NUM_6,
    NUM_7,
    NUM_8,
    NUM_9,
}

@Serializable
enum class EditAction { BACKSPACE, ENTER, CLEAR }

@Serializable
enum class PowerAction { STANDBY, WAKE, TOGGLE }

@Serializable
sealed interface Command {
    @Serializable
    @SerialName("key")
    data class Key(val key: RemoteKey, val long: Boolean = false) : Command

    @Serializable
    @SerialName("text")
    data class Text(val text: String) : Command

    @Serializable
    @SerialName("edit")
    data class Edit(val action: EditAction) : Command

    @Serializable
    @SerialName("launch")
    data class Launch(val packageName: String) : Command

    @Serializable
    @SerialName("power")
    data class Power(val action: PowerAction) : Command

    @Serializable
    @SerialName("apps")
    data object ListApps : Command

    @Serializable
    @SerialName("icon")
    data class AppIcon(val packageName: String) : Command

    @Serializable
    @SerialName("status")
    data object GetStatus : Command

    /** Moves the on-screen cursor. Both distances are fractions of the TV picture's width. */
    @Serializable
    @SerialName("pointer")
    data class Pointer(val dx: Float, val dy: Float) : Command

    @Serializable
    @SerialName("click")
    data class Click(val long: Boolean = false) : Command

    @Serializable
    @SerialName("scroll")
    data class Scroll(val dx: Float, val dy: Float) : Command

    /** A touch at a point of the TV picture, each coordinate from 0 to 1. */
    @Serializable
    @SerialName("tap")
    data class TapAt(val x: Float, val y: Float, val long: Boolean = false) : Command

    @Serializable
    @SerialName("swipe")
    data class SwipeAt(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val durationMs: Int = 200,
    ) : Command

    @Serializable
    @SerialName("preview")
    data class Preview(val maxWidth: Int = 640) : Command

    @Serializable
    @SerialName("seek")
    data class Seek(val positionMs: Long) : Command

    @Serializable
    @SerialName("seekBy")
    data class SeekBy(val deltaMs: Long) : Command

    @Serializable
    @SerialName("speed")
    data class Speed(val rate: Float) : Command

    @Serializable
    @SerialName("open")
    data class Open(val uri: String, val mime: String? = null, val title: String? = null) : Command

    @Serializable
    @SerialName("playing")
    data object GetNowPlaying : Command

    @Serializable
    @SerialName("art")
    data object Artwork : Command

    @Serializable
    @SerialName("call")
    data class Call(
        val feature: String,
        val action: String,
        val args: JsonObject = JsonObject(emptyMap()),
    ) : Command
}

@Serializable
data class NowPlaying(
    val app: String,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long? = null,
    val positionMs: Long = 0,
    val playing: Boolean,
    val speed: Float = 1f,
    val artId: String? = null,
    val canSeek: Boolean = false,
    val canSkipNext: Boolean = false,
    val canSkipPrevious: Boolean = false,
)

@Serializable
enum class AppCategory { STREAMING, MUSIC, GAMES, CALLS, OTHER }

@Serializable
data class AppEntry(
    val packageName: String,
    val label: String,
    val category: AppCategory,
    val tvBuild: Boolean = false,
)

@Serializable
enum class StickMode { TV, STANDBY }

@Serializable
data class StickStatus(
    val id: String = "",
    val name: String,
    val mode: StickMode,
    val screenOn: Boolean,
    val volume: Int,
    val volumeMax: Int,
    val muted: Boolean,
    val currentApp: String? = null,
    val batteryPercent: Int? = null,
    val batteryCelsius: Float? = null,
    val wifiRssi: Int? = null,
    val role: String,
)

@Serializable
enum class ErrorCode { FORBIDDEN, UNAVAILABLE, NOT_FOUND, BAD_REQUEST }

@Serializable
sealed interface Reply {
    @Serializable
    @SerialName("ok")
    data object Ok : Reply

    @Serializable
    @SerialName("error")
    data class Error(val code: ErrorCode, val message: String) : Reply

    @Serializable
    @SerialName("apps")
    data class Apps(val apps: List<AppEntry>) : Reply

    @Serializable
    @SerialName("icon")
    data class Icon(val packageName: String, val pngBase64: String) : Reply

    @Serializable
    @SerialName("status")
    data class Status(val status: StickStatus) : Reply

    @Serializable
    @SerialName("frame")
    data class Frame(val jpegBase64: String, val width: Int, val height: Int) : Reply

    @Serializable
    @SerialName("playing")
    data class Playing(val nowPlaying: NowPlaying?) : Reply

    @Serializable
    @SerialName("art")
    data class Art(val artId: String, val jpegBase64: String) : Reply

    @Serializable
    @SerialName("data")
    data class Data(val data: JsonElement) : Reply
}

@Serializable
sealed interface Event {
    @Serializable
    @SerialName("status")
    data class Status(val status: StickStatus) : Event

    @Serializable
    @SerialName("field")
    data class TextField(val focused: Boolean, val hint: String? = null, val secret: Boolean = false) : Event

    @Serializable
    @SerialName("playing")
    data class Playing(val nowPlaying: NowPlaying?) : Event

    @Serializable
    @SerialName("feature")
    data class Feature(val feature: String, val data: JsonElement) : Event
}

@Serializable
sealed interface Packet {
    @Serializable
    @SerialName("req")
    data class Request(val id: Long, val command: Command) : Packet

    @Serializable
    @SerialName("res")
    data class Response(val id: Long, val reply: Reply) : Packet

    @Serializable
    @SerialName("evt")
    data class Push(val event: Event) : Packet
}
