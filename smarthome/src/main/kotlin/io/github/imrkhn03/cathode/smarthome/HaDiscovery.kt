package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.StickMode
import io.github.imrkhn03.cathode.protocol.StickStatus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

const val HA_ONLINE = "online"
const val HA_OFFLINE = "offline"
const val HA_PRESS = "PRESS"
const val HA_ON = "ON"
const val HA_OFF = "OFF"

/** What a sensor or select publishes to mean "no value", which Home Assistant shows as unknown. */
const val HA_NONE = "None"

const val STATE_STANDBY = "standby"
const val STATE_IDLE = "idle"
const val STATE_PAUSED = "paused"
const val STATE_PLAYING = "playing"

private const val MANUFACTURER = "Cathode"
private const val MODEL = "Phone TV stick"

/** Home Assistant refuses a state longer than this. */
private const val MAX_STATE_LENGTH = 255

/**
 * The entities the stick offers. Home Assistant's MQTT integration has no media player, so the stick is
 * one device made of the parts it does have.
 */
enum class HaEntity(
    val component: String,
    val objectId: String,
    val label: String,
    val icon: String,
    val key: RemoteKey? = null,
) {
    STATE("sensor", "state", "State", "mdi:television"),
    APP("sensor", "app", "Current app", "mdi:apps"),
    TITLE("sensor", "title", "Title", "mdi:movie-open"),
    BATTERY_TEMPERATURE("sensor", "battery_temperature", "Battery temperature", "mdi:thermometer"),
    VOLUME("number", "volume", "Volume", "mdi:volume-high"),
    POWER("switch", "power", "Power", "mdi:power"),
    PLAY_PAUSE("button", "play_pause", "Play/pause", "mdi:play-pause", RemoteKey.PLAY_PAUSE),
    HOME("button", "home", "Home", "mdi:home", RemoteKey.HOME),
    BACK("button", "back", "Back", "mdi:keyboard-backspace", RemoteKey.BACK),
    UP("button", "up", "Up", "mdi:arrow-up-bold", RemoteKey.DPAD_UP),
    DOWN("button", "down", "Down", "mdi:arrow-down-bold", RemoteKey.DPAD_DOWN),
    LEFT("button", "left", "Left", "mdi:arrow-left-bold", RemoteKey.DPAD_LEFT),
    RIGHT("button", "right", "Right", "mdi:arrow-right-bold", RemoteKey.DPAD_RIGHT),
    OK("button", "ok", "OK", "mdi:checkbox-blank-circle", RemoteKey.OK),
    LAUNCH_APP("select", "launch_app", "Launch app", "mdi:rocket-launch"),
    ;

    val reportsState: Boolean get() = component != "button"
    val takesCommands: Boolean get() = component != "sensor"
}

data class HaTopics(
    val nodeId: String,
    val discoveryPrefix: String = "homeassistant",
    val baseTopic: String = "cathode",
) {
    val availability: String get() = "$baseTopic/$nodeId/availability"
    val commandFilter: String get() = "$baseTopic/$nodeId/+/set"

    /** Home Assistant publishes `online` here when it starts, which is the cue to announce again. */
    val birth: String get() = "$discoveryPrefix/status"

    fun config(entity: HaEntity): String = "$discoveryPrefix/${entity.component}/$nodeId/${entity.objectId}/config"
    fun state(entity: HaEntity): String = "$baseTopic/$nodeId/${entity.objectId}/state"
    fun command(entity: HaEntity): String = "$baseTopic/$nodeId/${entity.objectId}/set"
}

/** A node id Home Assistant accepts, which allows only letters, digits, underscore and hyphen. */
fun haNodeId(stickId: String): String {
    val safe = stickId.map { if (it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '_') it else '_' }.joinToString("")
    require(safe.isNotEmpty()) { "The stick needs an id to appear in Home Assistant" }
    return "cathode_$safe"
}

data class HaApp(val packageName: String, val label: String)

data class HaDevice(val name: String, val volumeMax: Int, val apps: List<HaApp>)

data class HaView(val status: StickStatus, val nowPlaying: NowPlaying?, val apps: List<HaApp>) {
    val device: HaDevice get() = HaDevice(status.name, status.volumeMax, apps.distinctBy { it.label })
}

private fun HaEntity.offeredBy(device: HaDevice): Boolean = when (this) {
    HaEntity.LAUNCH_APP -> device.apps.isNotEmpty()
    HaEntity.VOLUME -> device.volumeMax > 0
    else -> true
}

/**
 * One retained message per entity. An entity the device cannot offer right now gets an empty config, which
 * is how Home Assistant is told to drop it.
 */
fun discoveryMessages(topics: HaTopics, device: HaDevice): List<MqttMessage> = HaEntity.entries.map { entity ->
    val config = if (entity.offeredBy(device)) discoveryConfig(topics, device, entity).toString() else ""
    MqttMessage(topics.config(entity), config, retained = true)
}

fun discoveryConfig(topics: HaTopics, device: HaDevice, entity: HaEntity): JsonObject = buildJsonObject {
    put("name", entity.label)
    put("unique_id", "${topics.nodeId}_${entity.objectId}")
    put("icon", entity.icon)
    put("availability_topic", topics.availability)
    put("payload_available", HA_ONLINE)
    put("payload_not_available", HA_OFFLINE)
    if (entity.reportsState) put("state_topic", topics.state(entity))
    if (entity.takesCommands) put("command_topic", topics.command(entity))
    describe(entity, device)
    putJsonObject("device") {
        putJsonArray("identifiers") { add(topics.nodeId) }
        put("name", device.name)
        put("manufacturer", MANUFACTURER)
        put("model", MODEL)
    }
    putJsonObject("origin") { put("name", MANUFACTURER) }
}

private fun JsonObjectBuilder.describe(entity: HaEntity, device: HaDevice) {
    when (entity) {
        HaEntity.STATE -> {
            put("device_class", "enum")
            putJsonArray("options") { listOf(STATE_STANDBY, STATE_IDLE, STATE_PAUSED, STATE_PLAYING).forEach(::add) }
        }
        HaEntity.BATTERY_TEMPERATURE -> {
            put("device_class", "temperature")
            put("unit_of_measurement", "°C")
            put("state_class", "measurement")
            put("entity_category", "diagnostic")
        }
        HaEntity.VOLUME -> {
            put("min", 0)
            put("max", device.volumeMax)
            put("step", 1)
            put("mode", "slider")
        }
        HaEntity.POWER -> {
            put("payload_on", HA_ON)
            put("payload_off", HA_OFF)
        }
        HaEntity.LAUNCH_APP -> putJsonArray("options") { device.apps.forEach { add(it.label) } }
        else -> if (entity.key != null) put("payload_press", HA_PRESS)
    }
}

/** Everything to clear when the integration is switched off: the entities, their last states and the availability. */
fun removalMessages(topics: HaTopics): List<MqttMessage> {
    val configs = HaEntity.entries.map { topics.config(it) }
    val states = HaEntity.entries.filter { it.reportsState }.map { topics.state(it) }
    return (configs + states + topics.availability).map { MqttMessage(it, "", retained = true) }
}

private val StickStatus.isOn: Boolean get() = mode == StickMode.TV && screenOn

fun playbackState(status: StickStatus, nowPlaying: NowPlaying?): String = when {
    !status.isOn -> STATE_STANDBY
    nowPlaying == null -> STATE_IDLE
    nowPlaying.playing -> STATE_PLAYING
    else -> STATE_PAUSED
}

fun stateMessages(topics: HaTopics, view: HaView): List<MqttMessage> {
    val device = view.device
    return HaEntity.entries.filter { it.offeredBy(device) }.mapNotNull { entity ->
        stateOf(entity, view, device)?.let { MqttMessage(topics.state(entity), it, retained = true) }
    }
}

private fun stateOf(entity: HaEntity, view: HaView, device: HaDevice): String? {
    val status = view.status
    return when (entity) {
        HaEntity.STATE -> playbackState(status, view.nowPlaying)
        HaEntity.APP -> status.currentApp?.let { current -> device.labelOf(current) ?: current }.orEmpty()
        HaEntity.TITLE -> view.nowPlaying?.title.orEmpty().take(MAX_STATE_LENGTH)
        HaEntity.BATTERY_TEMPERATURE -> status.batteryCelsius?.let { String.format(Locale.ROOT, "%.1f", it) } ?: HA_NONE
        HaEntity.VOLUME -> status.volume.coerceIn(0, status.volumeMax).toString()
        HaEntity.POWER -> if (status.isOn) HA_ON else HA_OFF
        HaEntity.LAUNCH_APP -> status.currentApp?.let(device::labelOf) ?: HA_NONE
        else -> null
    }
}

private fun HaDevice.labelOf(packageName: String): String? = apps.firstOrNull { it.packageName == packageName }?.label

/**
 * The protocol commands a message on a command topic stands for. Anything unreadable gives none, and so
 * does a retained message, which would otherwise replay an old button press on every reconnect.
 */
fun commandsFor(topics: HaTopics, view: HaView, message: MqttMessage): List<Command> {
    if (message.retained) return emptyList()
    val device = view.device
    val entity = HaEntity.entries.firstOrNull {
        it.takesCommands && it.offeredBy(device) && topics.command(it) == message.topic
    } ?: return emptyList()
    val payload = message.payload.trim()
    return when (entity) {
        HaEntity.VOLUME -> volumeSteps(view.status, payload)
        HaEntity.POWER -> when (payload) {
            HA_ON -> listOf(Command.Power(PowerAction.WAKE))
            HA_OFF -> listOf(Command.Power(PowerAction.STANDBY))
            else -> emptyList()
        }
        HaEntity.LAUNCH_APP -> listOfNotNull(
            device.apps.firstOrNull { it.label == message.payload }?.let { Command.Launch(it.packageName) },
        )
        else -> listOfNotNull(entity.key?.takeIf { payload == HA_PRESS }?.let { Command.Key(it) })
    }
}

/** The protocol has no absolute volume, so a level becomes that many presses up or down from the current one. */
private fun volumeSteps(status: StickStatus, payload: String): List<Command> {
    val level = payload.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return emptyList()
    val steps = level.roundToInt().coerceIn(0, status.volumeMax) - status.volume
    val key = if (steps > 0) RemoteKey.VOLUME_UP else RemoteKey.VOLUME_DOWN
    return List(abs(steps)) { Command.Key(key) }
}
