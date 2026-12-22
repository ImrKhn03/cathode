package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * What a remote phone tells the TV about itself: a call ringing, a notification from an app the owner chose,
 * the next few calendar events. The TV acts only on what [PhoneSettings] switched on.
 */
class PhoneFeature(
    private val settings: Stored<PhoneSettings>,
    private val phone: PhoneAware,
    private val nudges: CalendarNudges,
) : Feature {
    override val name = "phone"

    override fun permission(action: String): Permission? = when (action) {
        "call.started", "call.ended", "notification", "calendar" -> Permission.TEXT
        "settings.get" -> Permission.READ
        "settings.set" -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        "call.started" -> {
            phone.onCallStarted(args.optionalString("caller"))
            buildJsonObject { put("calls", settings.value.value.calls) }
        }
        "call.ended" -> {
            phone.onCallEnded()
            buildJsonObject { put("calls", settings.value.value.calls) }
        }
        "notification" -> {
            val outcome = phone.onNotification(
                PhoneNotification(
                    packageName = args.string("packageName"),
                    key = args.string("key"),
                    title = args.string("title"),
                    text = args.optionalString("text"),
                ),
            )
            buildJsonObject { put("shown", outcome == ToastOutcome.ACCEPTED) }
        }
        "calendar" -> {
            val events = (args["events"] as? JsonArray ?: throw badRequest("events is missing")).map(::event)
            if (events.size > MAX_EVENTS) throw badRequest("Send at most $MAX_EVENTS events")
            nudges.setEvents(PHONE_SOURCE, events)
            buildJsonObject { put("events", events.size) }
        }
        "settings.get" -> settingsJson(settings.value.value)
        "settings.set" -> settingsJson(change(args))
        else -> throw FeatureException(ErrorCode.NOT_FOUND, "phone has no $action")
    }

    private fun event(item: JsonElement): CalendarEvent {
        val event = item as? JsonObject ?: throw badRequest("Each event is an object")
        val startsAt = (event["startsAtMs"] as? JsonPrimitive)?.longOrNull ?: throw badRequest("An event needs startsAtMs")
        return CalendarEvent(event.string("id"), event.string("title"), startsAt)
    }

    private fun change(args: JsonObject): PhoneSettings = try {
        settings.update { now ->
            now.copy(
                calls = flag(args, "calls") ?: now.calls,
                notificationApps = (args["notificationApps"] as? JsonArray)
                    ?.map { (it as? JsonPrimitive)?.contentOrNull ?: throw badRequest("notificationApps holds package names") }
                    ?.toSet()
                    ?: now.notificationApps,
                calendarNudges = flag(args, "calendarNudges") ?: now.calendarNudges,
                presence = flag(args, "presence") ?: now.presence,
                nudgeMinutes = args["nudgeMinutes"]?.let { (it as? JsonPrimitive)?.intOrNull ?: throw badRequest("nudgeMinutes is a number") }
                    ?: now.nudgeMinutes,
            )
        }
    } catch (e: IllegalArgumentException) {
        throw badRequest(e.message.orEmpty())
    }

    private fun flag(args: JsonObject, key: String): Boolean? =
        args[key]?.let { (it as? JsonPrimitive)?.booleanOrNull ?: throw badRequest("$key is true or false") }

    private fun settingsJson(chosen: PhoneSettings): JsonElement = AutomationJson.encodeToJsonElement(PhoneSettings.serializer(), chosen)

    private companion object {
        const val MAX_EVENTS = 50
        const val PHONE_SOURCE = "phone"
    }
}
