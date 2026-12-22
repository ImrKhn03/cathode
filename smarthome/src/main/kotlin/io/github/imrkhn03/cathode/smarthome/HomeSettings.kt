package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.pairing.BlobStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** [discovery] is the Home Assistant integration's switch. Turning it off removes the stick's entities. */
@Serializable
data class MqttSettings(
    val brokerUrl: String? = null,
    val username: String? = null,
    val password: Secret? = null,
    val discovery: Boolean = false,
)

@Serializable
data class HomeAssistantSettings(
    val url: String? = null,
    val token: Secret? = null,
)

@Serializable
data class BiasSettings(
    val on: Boolean = false,
    val host: String? = null,
    val port: Int = WLED_REALTIME_PORT,
    val layout: StripLayout = StripLayout(),
    val maxBrightness: Int = 255,
    val smoothing: Float = 0.5f,
    val framesPerSecond: Int = 20,
) {
    val ready: Boolean get() = host != null && layout.ledCount > 0
}

@Serializable
data class HomeSettings(
    val mqtt: MqttSettings = MqttSettings(),
    val homeAssistant: HomeAssistantSettings = HomeAssistantSettings(),
    val scenes: SceneMapping = SceneMapping(),
    val namedScenes: List<NamedScene> = emptyList(),
    val doorbell: DoorbellSettings = DoorbellSettings(),
    val bias: BiasSettings = BiasSettings(),
)

/** The message names the setting that is wrong and never repeats a value, so it is safe to show and log. */
class InvalidSettingsException(message: String) : Exception(message)

private const val MAX_LEDS = 1_500
private const val MAX_NAMED_SCENES = 32
private const val MAX_SCENE_COMMANDS = 16
private const val MAX_TITLE_LENGTH = 80
private const val MAX_WAIT_MS = 600_000L
private const val MIN_DISMISS_MS = 1_000L
private const val MAX_SMOOTHING = 0.95f
private const val MIN_DEPTH = 0.01f
private const val MAX_DEPTH = 0.5f
private const val MAX_FRAMES_PER_SECOND = 60
private val PORTS = 1..65_535
private val HOST = Regex("[A-Za-z0-9._:\\-]{1,253}")

private fun demand(valid: Boolean, problem: String) {
    if (!valid) throw InvalidSettingsException(problem)
}

private fun String?.orNullIfBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/** The settings with addresses in their normal form and blanks as unset. Throws [InvalidSettingsException]. */
fun HomeSettings.validated(): HomeSettings = copy(
    mqtt = mqtt.validated(),
    homeAssistant = homeAssistant.validated(),
    namedScenes = namedScenes.validated(),
    doorbell = doorbell.validated(),
    bias = bias.validated(),
)

private fun MqttSettings.validated(): MqttSettings {
    val broker = brokerUrl.orNullIfBlank()?.let {
        normalizeBrokerUrl(it) ?: throw InvalidSettingsException("mqtt.brokerUrl is not a broker address")
    }
    return copy(
        brokerUrl = broker,
        username = username.orNullIfBlank(),
        password = password?.takeIf { it.value.isNotEmpty() },
    )
}

private fun HomeAssistantSettings.validated(): HomeAssistantSettings {
    val address = url.orNullIfBlank()?.let {
        normalizeHomeAssistantUrl(it) ?: throw InvalidSettingsException("homeAssistant.url is not an http address")
    }
    return copy(url = address, token = token?.takeIf { it.value.isNotBlank() }?.let { Secret(it.value.trim()) })
}

private fun List<NamedScene>.validated(): List<NamedScene> {
    val scenes = map { it.copy(name = it.name.trim()) }
    demand(scenes.size <= MAX_NAMED_SCENES, "namedScenes holds at most $MAX_NAMED_SCENES")
    demand(scenes.all { it.name.isNotEmpty() && it.name.length <= MAX_TITLE_LENGTH }, "namedScenes need a short name")
    demand(scenes.distinctBy { it.name.lowercase() }.size == scenes.size, "namedScenes need different names")
    demand(scenes.all { it.commands.size <= MAX_SCENE_COMMANDS }, "namedScenes hold at most $MAX_SCENE_COMMANDS commands each")
    demand(scenes.all { it.scene == null || it.scene.domain == "scene" }, "namedScenes can only use scene entities")
    return scenes
}

private fun DoorbellSettings.validated(): DoorbellSettings {
    val heading = title.trim()
    val watched = topic.orNullIfBlank()
    demand(heading.isNotEmpty() && heading.length <= MAX_TITLE_LENGTH, "doorbell.title must be a short line")
    demand(watched == null || watched.none { it == '+' || it == '#' || it.isISOControl() }, "doorbell.topic must be one topic, not a filter")
    demand(camera == null || camera.domain == "camera", "doorbell.camera must be a camera entity")
    demand(debounceMs in 0..MAX_WAIT_MS, "doorbell.debounceMs is out of range")
    demand(dismissAfterMs in MIN_DISMISS_MS..MAX_WAIT_MS, "doorbell.dismissAfterMs is out of range")
    return copy(title = heading, topic = watched, ringPayload = ringPayload.orNullIfBlank())
}

private fun BiasSettings.validated(): BiasSettings {
    val address = host.orNullIfBlank()
    demand(address == null || HOST.matches(address), "bias.host must be a host name or address")
    demand(port in PORTS, "bias.port is not a port")
    demand(maxBrightness in 0..255, "bias.maxBrightness goes from 0 to 255")
    demand(smoothing.isFinite() && smoothing in 0f..MAX_SMOOTHING, "bias.smoothing goes from 0 to $MAX_SMOOTHING")
    demand(framesPerSecond in 1..MAX_FRAMES_PER_SECOND, "bias.framesPerSecond goes from 1 to $MAX_FRAMES_PER_SECOND")
    demand(listOf(layout.top, layout.right, layout.bottom, layout.left).all { it in 0..MAX_LEDS }, "bias.layout counts cannot be negative")
    demand(layout.ledCount <= MAX_LEDS, "bias.layout holds at most $MAX_LEDS LEDs")
    demand(layout.depth.isFinite() && layout.depth in MIN_DEPTH..MAX_DEPTH, "bias.layout.depth goes from $MIN_DEPTH to $MAX_DEPTH")
    return copy(host = address)
}

private val SECRET_FIELDS = mapOf("mqtt" to "password", "homeAssistant" to "token")

private fun setFlag(field: String): String = "${field}Set"

/** The settings as a remote may see them: each secret replaced by whether one is set. */
fun HomeSettings.redacted(): JsonObject {
    val all = StrictJson.encodeToJsonElement(HomeSettings.serializer(), this).jsonObject
    return JsonObject(
        all.mapValues { (section, value) ->
            val field = SECRET_FIELDS[section] ?: return@mapValues value
            val fields = value.jsonObject
            JsonObject(fields - field + (setFlag(field) to JsonPrimitive(fields[field] != JsonNull)))
        },
    )
}

/**
 * The settings with [patch] laid over them. Only the fields the patch names change, a secret is set by its
 * own field and cleared by null, and anything unknown or invalid throws [InvalidSettingsException].
 */
fun HomeSettings.patched(patch: JsonObject): HomeSettings {
    val current = StrictJson.encodeToJsonElement(HomeSettings.serializer(), this)
    val incoming = JsonObject(
        patch.mapValues { (section, value) ->
            val field = SECRET_FIELDS[section]
            if (field != null && value is JsonObject) JsonObject(value - setFlag(field)) else value
        },
    )
    val merged = try {
        StrictJson.decodeFromJsonElement(HomeSettings.serializer(), overlay(current, incoming))
    } catch (e: SerializationException) {
        throw InvalidSettingsException(UNREADABLE)
    } catch (e: IllegalArgumentException) {
        throw InvalidSettingsException(UNREADABLE)
    }
    return merged.validated()
}

private const val UNREADABLE = "The settings are not in the expected shape"

private fun overlay(base: JsonElement?, patch: JsonElement): JsonElement =
    if (base is JsonObject && patch is JsonObject) {
        JsonObject(base + patch.mapValues { (key, value) -> overlay(base[key], value) })
    } else {
        patch
    }

/** [blobs] holds a broker password and a Home Assistant token, so it must be the encrypted kind. */
class HomeSettingsStore(private val blobs: BlobStore) {
    private val lock = Any()
    private val state = MutableStateFlow(load())

    val settings: StateFlow<HomeSettings> = state.asStateFlow()

    fun update(change: (HomeSettings) -> HomeSettings): HomeSettings = synchronized(lock) {
        val next = change(state.value)
        blobs.write(LenientJson.encodeToString(HomeSettings.serializer(), next).encodeToByteArray())
        state.value = next
        next
    }

    private fun load(): HomeSettings {
        val bytes = blobs.read() ?: return HomeSettings()
        return try {
            LenientJson.decodeFromString(HomeSettings.serializer(), bytes.decodeToString())
        } catch (e: SerializationException) {
            HomeSettings()
        } catch (e: IllegalArgumentException) {
            HomeSettings()
        }
    }
}
