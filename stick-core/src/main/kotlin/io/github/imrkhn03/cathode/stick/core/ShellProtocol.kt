package io.github.imrkhn03.cathode.stick.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * The loopback port the privileged shell listens on. Android's SELinux rules stop an app connecting to a
 * Unix socket the shell owns, so the shell checks who connected by the uid the kernel lists for the socket.
 */
const val SHELL_PORT = 47128

/**
 * The uid that owns the connection from [clientPort] to [serverPort], from the text of `/proc/net/tcp` or
 * `/proc/net/tcp6`. Only established connections count.
 */
fun tcpOwnerUid(table: String, clientPort: Int, serverPort: Int): Int? = table.lineSequence().drop(1).mapNotNull { line ->
    val fields = line.trim().split(Regex("\\s+"))
    if (fields.size < UID_FIELD + 1 || fields[STATE_FIELD] != ESTABLISHED) return@mapNotNull null
    val local = fields[LOCAL_FIELD].substringAfterLast(':').toIntOrNull(HEX)
    val remote = fields[REMOTE_FIELD].substringAfterLast(':').toIntOrNull(HEX)
    if (local == clientPort && remote == serverPort) fields[UID_FIELD].toIntOrNull() else null
}.firstOrNull()

private const val LOCAL_FIELD = 1
private const val REMOTE_FIELD = 2
private const val STATE_FIELD = 3
private const val UID_FIELD = 7
private const val ESTABLISHED = "01"
private const val HEX = 16

@Serializable
sealed interface ShellRequest {
    @Serializable
    @SerialName("ping")
    data object Ping : ShellRequest

    /** The phone's own panel, off while the picture still goes to the monitor. */
    @Serializable
    @SerialName("panel")
    data class Panel(val on: Boolean) : ShellRequest

    /** A null [width] goes back to the monitor's own preferred mode. */
    @Serializable
    @SerialName("display-mode")
    data class DisplayMode(val displayId: Int, val width: Int? = null, val height: Int? = null, val refreshRate: Float? = null) : ShellRequest

    /** Lets the app capture the TV's sound without the consent dialog nobody could answer. */
    @Serializable
    @SerialName("allow-capture")
    data class AllowCapture(val packageName: String) : ShellRequest

    /**
     * Moves the screens that opened over [guardPackage]'s guard on the phone's dark panel to [displayId].
     * Replies with how many were moved.
     */
    @Serializable
    @SerialName("carry-to-tv")
    data class CarryToTv(val displayId: Int, val guardPackage: String) : ShellRequest

    /** Replies with the app behind the phone's assistant setting. */
    @Serializable
    @SerialName("assistant-app")
    data object AssistantApp : ShellRequest

    /**
     * Calls the phone's own assistant and carries it to [displayId], since a phone opens it on its own screen.
     * Replies with the number of the assistant's task.
     */
    @Serializable
    @SerialName("assistant")
    data class Assistant(val displayId: Int) : ShellRequest

    /** Replies with an [AssistantReport] on the task [Assistant] opened. */
    @Serializable
    @SerialName("assistant-check")
    data class AssistantCheck(val taskId: Int) : ShellRequest

    /** Puts the assistant away, if [taskId] is still its task. */
    @Serializable
    @SerialName("assistant-dismiss")
    data class AssistantDismiss(val taskId: Int) : ShellRequest

    /**
     * Waits a few seconds for another app to start the phone's YouTube app with a link the TV's own page
     * can show, stops that start and replies with the link; replies with nothing when none came. Such
     * starts are stopped only while this keeps being asked.
     */
    @Serializable
    @SerialName("youtube-link")
    data object YouTubeLink : ShellRequest

    /**
     * One thing a mouse did, to be played on [displayId] as a real mouse event at ([x], [y]) in that
     * display's pixels. [across] and [up] are wheel notches and matter to a scroll only.
     */
    @Serializable
    @SerialName("mouse")
    data class Mouse(
        val displayId: Int,
        val act: MouseAct,
        val x: Float,
        val y: Float,
        val across: Float = 0f,
        val up: Float = 0f,
    ) : ShellRequest

    @Serializable
    @SerialName("gamepad")
    data class Gamepad(val slot: Int, val state: GamepadState) : ShellRequest

    @Serializable
    @SerialName("gamepad-close")
    data class GamepadClose(val slot: Int) : ShellRequest
}

@Serializable
data class ShellReply(val ok: Boolean, val detail: String? = null)

object ShellWire {
    private val json = Json { classDiscriminator = "op"; ignoreUnknownKeys = true; encodeDefaults = false }

    fun encode(request: ShellRequest): String = json.encodeToString(ShellRequest.serializer(), request)

    fun encode(reply: ShellReply): String = json.encodeToString(ShellReply.serializer(), reply)

    fun request(line: String): ShellRequest? = try {
        json.decodeFromString(ShellRequest.serializer(), line)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    fun reply(line: String): ShellReply? = try {
        json.decodeFromString(ShellReply.serializer(), line)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** The numbers are the HID buttons Linux maps to these gamepad buttons, so Android sees a standard pad. */
@Serializable
enum class PadButton(val hid: Int?) {
    A(1), B(2), X(4), Y(5), L1(7), R1(8), SELECT(11), START(12), HOME(13), L3(14), R3(15),
    UP(null), DOWN(null), LEFT(null), RIGHT(null),
}

/** Sticks run from -1 to 1 with up negative, as Android reports them; triggers from 0 to 1. */
@Serializable
data class GamepadState(
    val buttons: Set<PadButton> = emptySet(),
    val leftX: Float = 0f,
    val leftY: Float = 0f,
    val rightX: Float = 0f,
    val rightY: Float = 0f,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f,
)

const val GAMEPAD_REPORT_SIZE = 13
const val HAT_CENTRED = 8
const val UHID_DESTROY = 1
const val UHID_CREATE2 = 11
const val UHID_INPUT2 = 12
const val BUS_VIRTUAL = 0x06

/** Sixteen buttons, a hat, two 16-bit sticks and two 8-bit triggers, with no report id. */
val GAMEPAD_DESCRIPTOR: ByteArray = intArrayOf(
    0x05, 0x01, 0x09, 0x05, 0xA1, 0x01,
    0x05, 0x09, 0x19, 0x01, 0x29, 0x10, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x10, 0x81, 0x02,
    0x05, 0x01, 0x09, 0x39, 0x15, 0x00, 0x25, 0x07, 0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14,
    0x75, 0x04, 0x95, 0x01, 0x81, 0x42, 0x65, 0x00, 0x75, 0x04, 0x95, 0x01, 0x81, 0x03,
    0x09, 0x30, 0x09, 0x31, 0x09, 0x32, 0x09, 0x35, 0x16, 0x01, 0x80, 0x26, 0xFF, 0x7F, 0x75, 0x10, 0x95, 0x04, 0x81, 0x02,
    0x05, 0x02, 0x09, 0xC5, 0x09, 0xC4, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x02, 0x81, 0x02,
    0xC0,
).map { it.toByte() }.toByteArray()

fun gamepadReport(state: GamepadState): ByteArray {
    val buf = ByteBuffer.allocate(GAMEPAD_REPORT_SIZE).order(ByteOrder.LITTLE_ENDIAN)
    val bits = state.buttons.mapNotNull { it.hid }.fold(0) { all, hid -> all or (1 shl (hid - 1)) }
    buf.putShort(bits.toShort())
    buf.put(hat(state.buttons).toByte())
    for (axis in listOf(state.leftX, state.leftY, state.rightX, state.rightY)) buf.putShort(stick(axis))
    buf.put(trigger(state.leftTrigger))
    buf.put(trigger(state.rightTrigger))
    return buf.array()
}

/** UHID_CREATE2 as `struct uhid_event` lays it out, cut after the descriptor as the kernel allows. */
fun uhidCreate2(name: String, vendor: Int, product: Int, descriptor: ByteArray): ByteArray {
    val buf = ByteBuffer.allocate(CREATE2_HEADER + descriptor.size).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(UHID_CREATE2)
    buf.put(name.toByteArray(Charsets.UTF_8).copyOf(NAME_SIZE).also { it[NAME_SIZE - 1] = 0 })
    buf.position(buf.position() + PHYS_SIZE + UNIQ_SIZE)
    buf.putShort(descriptor.size.toShort())
    buf.putShort(BUS_VIRTUAL.toShort())
    buf.putInt(vendor)
    buf.putInt(product)
    buf.putInt(0)
    buf.putInt(0)
    buf.put(descriptor)
    return buf.array()
}

fun uhidInput2(report: ByteArray): ByteArray =
    ByteBuffer.allocate(INPUT2_HEADER + report.size).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(UHID_INPUT2).putShort(report.size.toShort()).put(report).array()

fun uhidDestroy(): ByteArray = ByteBuffer.allocate(Int.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).putInt(UHID_DESTROY).array()

/** Adds up Report Size × Report Count for every Input item, the bits one report carries. */
fun descriptorInputBits(descriptor: ByteArray): Int {
    var size = 0
    var count = 0
    var total = 0
    var at = 0
    while (at < descriptor.size) {
        val prefix = descriptor[at].toInt() and 0xFF
        val length = when (prefix and 0x03) { 3 -> 4; else -> prefix and 0x03 }
        var value = 0
        for (i in 0 until length) value = value or ((descriptor[at + 1 + i].toInt() and 0xFF) shl (8 * i))
        when (prefix and 0xFC) {
            0x74 -> size = value
            0x94 -> count = value
            0x80 -> total += size * count
        }
        at += 1 + length
    }
    return total
}

private fun hat(buttons: Set<PadButton>): Int {
    val x = (if (PadButton.RIGHT in buttons) 1 else 0) - (if (PadButton.LEFT in buttons) 1 else 0)
    val y = (if (PadButton.DOWN in buttons) 1 else 0) - (if (PadButton.UP in buttons) 1 else 0)
    return when (x to y) {
        0 to -1 -> 0
        1 to -1 -> 1
        1 to 0 -> 2
        1 to 1 -> 3
        0 to 1 -> 4
        -1 to 1 -> 5
        -1 to 0 -> 6
        -1 to -1 -> 7
        else -> HAT_CENTRED
    }
}

private fun stick(value: Float): Short = (value.coerceIn(-1f, 1f) * STICK_MAX).roundToInt().toShort()

private fun trigger(value: Float): Byte = (value.coerceIn(0f, 1f) * TRIGGER_MAX).roundToInt().toByte()

private const val STICK_MAX = 32767
private const val TRIGGER_MAX = 255
private const val NAME_SIZE = 128
private const val PHYS_SIZE = 64
private const val UNIQ_SIZE = 64
private const val CREATE2_HEADER = 280
private const val INPUT2_HEADER = 6
