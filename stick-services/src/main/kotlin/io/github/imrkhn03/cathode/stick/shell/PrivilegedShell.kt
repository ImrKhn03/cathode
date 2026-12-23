package io.github.imrkhn03.cathode.stick.shell

import android.content.Context
import android.util.Log
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.stick.core.GamepadState
import io.github.imrkhn03.cathode.stick.core.ShellReply
import io.github.imrkhn03.cathode.stick.core.ShellRequest
import io.github.imrkhn03.cathode.stick.display.DisplayController
import io.github.imrkhn03.cathode.stick.system.SystemStore
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * What Cathode does when the privileged shell is running: the phone's panel goes dark while the monitor
 * shows the picture, phones become gamepads, and the monitor's mode can be picked. Without it, all of this
 * reports itself unavailable and the rest of Cathode works as before.
 */
class PrivilegedShell internal constructor(
    private val context: Context,
    private val displays: DisplayController,
    private val store: SystemStore,
) {
    val client = ShellClient()

    val panelOffWithMonitor: Flow<Boolean> = store.data.map { it[SystemStore.PANEL_OFF] ?: true }

    /** Moves what opened over the guard on the phone's dark panel to the TV. Returns how many screens moved. */
    suspend fun carryToTv(): Int {
        val reply = client.send(ShellRequest.CarryToTv(displays.targetDisplayId(), context.packageName))
        return reply?.takeIf { it.ok }?.detail?.toIntOrNull() ?: 0
    }

    suspend fun setPanelOffWithMonitor(on: Boolean) = store.put(SystemStore.PANEL_OFF, on)

    /** Lets the app capture the TV's sound for private listening and subtitles; false without the shell. */
    suspend fun allowSoundCapture(): Boolean = client.send(ShellRequest.AllowCapture(context.packageName))?.ok == true

    suspend fun run() = coroutineScope {
        launch { client.watch {} }
        combine(
            client.connected,
            displays.displays.map { it.external != null }.distinctUntilChanged(),
            panelOffWithMonitor,
        ) { connected, monitor, wanted -> if (connected) !(monitor && wanted) else null }
            .distinctUntilChanged()
            .collect { panelOn ->
                if (panelOn == null) return@collect
                val reply = client.send(ShellRequest.Panel(panelOn))
                if (reply?.ok != true) Log.w(TAG, "Panel ${if (panelOn) "on" else "off"} failed: ${reply?.detail ?: "no shell"}")
            }
    }

    internal val feature: Feature = object : Feature {
        override val name = "shell"

        override fun permission(action: String): Permission? = when (action) {
            "status" -> Permission.READ
            "gamepad", "gamepad.close" -> Permission.NAVIGATE
            "panel", "display.mode" -> Permission.MANAGE
            else -> null
        }

        override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
            "status" -> buildJsonObject { put("running", client.send(ShellRequest.Ping)?.ok == true) }
            "panel" -> {
                setPanelOffWithMonitor(args.bool("offWithMonitor"))
                buildJsonObject { put("offWithMonitor", args.bool("offWithMonitor")) }
            }
            "gamepad" -> reply(ShellRequest.Gamepad(args.slot(), padState(args["state"])))
            "gamepad.close" -> reply(ShellRequest.GamepadClose(args.slot()))
            "display.mode" -> {
                val id = displays.displays.value.external?.id ?: throw FeatureException(ErrorCode.UNAVAILABLE, "No monitor is connected")
                reply(
                    ShellRequest.DisplayMode(
                        id,
                        (args["width"] as? JsonPrimitive)?.intOrNull,
                        (args["height"] as? JsonPrimitive)?.intOrNull,
                        (args["refreshRate"] as? JsonPrimitive)?.floatOrNull,
                    ),
                )
            }
            else -> throw FeatureException(ErrorCode.NOT_FOUND, "shell has no $action")
        }
    }

    private suspend fun reply(request: ShellRequest): JsonElement {
        val reply: ShellReply = client.send(request)
            ?: throw FeatureException(ErrorCode.UNAVAILABLE, "The privileged shell is not running. Start it with scripts/shell.sh")
        if (!reply.ok) throw FeatureException(ErrorCode.UNAVAILABLE, reply.detail ?: "The shell could not do that")
        return buildJsonObject {
            put("ok", true)
            reply.detail?.let { put("detail", it) }
        }
    }

    private fun JsonObject.bool(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: throw FeatureException(ErrorCode.BAD_REQUEST, "$key is true or false")

    private fun JsonObject.slot(): Int =
        (this["slot"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..MAX_PADS }
            ?: throw FeatureException(ErrorCode.BAD_REQUEST, "slot is 1 to $MAX_PADS")

    private fun padState(value: JsonElement?): GamepadState = try {
        value?.let { json.decodeFromJsonElement(GamepadState.serializer(), it) } ?: GamepadState()
    } catch (_: SerializationException) {
        throw FeatureException(ErrorCode.BAD_REQUEST, "That is not a gamepad state")
    } catch (_: IllegalArgumentException) {
        throw FeatureException(ErrorCode.BAD_REQUEST, "That is not a gamepad state")
    }

    private companion object {
        const val MAX_PADS = 4
        const val TAG = "CathodeShell"
        val json = Json { ignoreUnknownKeys = true }
    }
}
