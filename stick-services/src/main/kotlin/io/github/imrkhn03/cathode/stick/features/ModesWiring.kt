package io.github.imrkhn03.cathode.stick.features

import io.github.imrkhn03.cathode.automation.ActionSink
import io.github.imrkhn03.cathode.automation.CalendarEvent
import io.github.imrkhn03.cathode.automation.CalendarNudges
import io.github.imrkhn03.cathode.automation.HomePresence
import io.github.imrkhn03.cathode.automation.PhoneSettings
import io.github.imrkhn03.cathode.automation.RoutineEngine
import io.github.imrkhn03.cathode.automation.RoutineEvent
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.social.DeskState
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.desk.DeskSwitcher
import io.github.imrkhn03.cathode.stick.travel.TravelWatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Household phones coming and going, read from their remotes' connections. Arriving wakes ambient mode and
 * leaving pauses playback, when the owner switched presence on; routines hear both either way.
 */
internal suspend fun followPresence(
    runtime: StickRuntime,
    engine: RoutineEngine,
    actions: ActionSink,
    settings: StateFlow<PhoneSettings>,
) = coroutineScope {
    val presence = HomePresence(PRESENCE_GRACE_MS)
    val changes = Channel<List<String>>(Channel.CONFLATED)
    launch { runtime.server.connected.collect { remotes -> changes.send(remotes.map { it.deviceId }) } }
    var before = emptyList<String>()
    while (true) {
        val wait = presence.nextCheckAtMs()?.let { (it - System.currentTimeMillis()).coerceAtLeast(0) }
        val now = if (wait == null) changes.receive() else withTimeoutOrNull(wait) { changes.receive() }
        val at = System.currentTimeMillis()
        val events = buildList {
            if (now != null) {
                val household = now.filter { isHousehold(runtime, it) }
                for (id in household - before.toSet()) presence.connected(id, at)?.let(::add)
                for (id in before - household.toSet()) presence.disconnected(id, at)
                before = household
            }
            presence.tick(at)?.let(::add)
        }
        for (event in events) {
            engine.onEvent(event)
            if (!settings.value.presence) continue
            when (event) {
                RoutineEvent.PRESENCE_ARRIVED -> withContext(Dispatchers.Main) {
                    if (!runtime.power.screenOn || runtime.media.current()?.playing != true) {
                        runtime.power.wake()
                        runtime.ambient.preview()
                    }
                }
                RoutineEvent.PRESENCE_LEFT -> actions.pause()
                else -> Unit
            }
        }
    }
}

private fun isHousehold(runtime: StickRuntime, id: String): Boolean =
    runtime.registry.find(id)?.role.let { it == DeviceRole.OWNER || it == DeviceRole.HOUSEHOLD }

/** The TV phone's own calendar, read every so often while nudges are on. */
internal suspend fun followOwnCalendar(runtime: StickRuntime, nudges: CalendarNudges, settings: StateFlow<PhoneSettings>) {
    while (true) {
        if (settings.value.calendarNudges) {
            val now = System.currentTimeMillis()
            val events = runtime.ambientFeed.agenda(now, now + CALENDAR_AHEAD_MS)
                .filterNot { it.allDay }
                .map { CalendarEvent("${it.title}@${it.startMs}", it.title, it.startMs) }
            nudges.setEvents(OWN_CALENDAR, events)
        }
        delay(CALENDAR_EVERY_MS)
    }
}

/** Desk mode and travel mode for remotes: where the TV is, and the switch to DeX and back. */
internal class ModesFeature(private val desk: DeskSwitcher, private val travel: TravelWatch) : Feature {
    override val name = "modes"

    override fun permission(action: String): Permission? = when (action) {
        "status" -> Permission.READ
        "desk" -> Permission.POWER
        "travel.home" -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        "status" -> status()
        "desk" -> {
            val target = (args["to"] as? JsonPrimitive)?.contentOrNull?.uppercase()
                ?.let { wanted -> DeskState.entries.firstOrNull { it.name == wanted } }
                ?: throw FeatureException(ErrorCode.BAD_REQUEST, "Say to: tv or desk")
            if (target == DeskState.DESK && !desk.available) throw FeatureException(ErrorCode.UNAVAILABLE, "Desk mode needs Samsung DeX")
            desk.switchTo(target)
            status()
        }
        "travel.home" -> {
            if (!travel.markHome()) throw FeatureException(ErrorCode.UNAVAILABLE, "The TV is not on a network, or no screen is connected")
            status()
        }
        else -> throw FeatureException(ErrorCode.NOT_FOUND, "modes has no $action")
    }

    private fun status(): JsonElement {
        val where = travel.travel.value
        return buildJsonObject {
            put("desk", desk.desk.value.name.lowercase())
            put("deskAvailable", desk.available)
            put("network", where.network)
            put("homeNetwork", where.homeNetwork)
            put("away", where.away)
            put("loginUrl", where.loginUrl)
        }
    }
}

private const val PRESENCE_GRACE_MS = 3 * 60_000L
private const val CALENDAR_AHEAD_MS = 24 * 60 * 60_000L
private const val CALENDAR_EVERY_MS = 15 * 60_000L
private const val OWN_CALENDAR = "tv"
