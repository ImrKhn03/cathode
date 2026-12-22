package io.github.imrkhn03.cathode.automation

import kotlinx.coroutines.flow.update
import io.github.imrkhn03.cathode.pairing.BlobStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** Everything here is off until the user asks for it. */
@Serializable
data class PhoneSettings(
    val calls: Boolean = false,
    val notificationApps: Set<String> = emptySet(),
    val calendarNudges: Boolean = false,
    val nudgeMinutes: Int = 5,
    val presence: Boolean = false,
)

fun PhoneSettings.validated(): PhoneSettings {
    require(nudgeMinutes in 1..MAX_NUDGE_MINUTES) { "A nudge comes 1 to $MAX_NUDGE_MINUTES minutes ahead" }
    require(notificationApps.size <= MAX_APPS && notificationApps.none { it.isBlank() }) { "That list of apps cannot be kept" }
    return this
}

fun phoneSettings(store: BlobStore): Stored<PhoneSettings> =
    Stored(store, PhoneSettings.serializer(), PhoneSettings(), PhoneSettings::validated)

/** [key] is the phone's own name for the notification, the same each time it is updated. */
data class PhoneNotification(val packageName: String, val key: String, val title: String, val text: String? = null)

class PhoneAware(
    private val sink: ActionSink,
    private val toasts: ToastQueue,
    private val clock: WallClock,
    private val settings: StateFlow<PhoneSettings>,
    private val playing: () -> Boolean,
) {
    private val mutex = Mutex()
    private var call: Call? = null

    suspend fun onCallStarted(caller: String?) {
        mutex.withLock {
            if (call != null || !settings.value.calls) return
            val wasPlaying = playing()
            if (wasPlaying) quietly { sink.pause() }
            val toastId = "call:${clock.nowMs()}"
            val name = caller?.trim()?.take(MAX_TITLE)?.ifEmpty { null }
            toasts.post(
                Toast(
                    id = toastId,
                    title = name ?: INCOMING_CALL,
                    body = INCOMING_CALL.takeIf { name != null },
                    priority = ToastPriority.URGENT,
                    durationMs = CALL_TOAST_MS,
                ),
            )
            call = Call(toastId, wasPlaying)
        }
    }

    /** Playback comes back only when the call was what stopped it. */
    suspend fun onCallEnded() {
        mutex.withLock {
            val ended = call ?: return
            call = null
            toasts.dismiss(ended.toastId)
            if (ended.wasPlaying) quietly { sink.resume() }
        }
    }

    /** Null when the app is not one the user chose. The same words from the same notification show once. */
    fun onNotification(notification: PhoneNotification): ToastOutcome? {
        if (notification.packageName !in settings.value.notificationApps) return null
        val title = notification.title.trim().take(MAX_TITLE)
        val body = notification.text?.trim()?.take(MAX_BODY)?.ifEmpty { null }
        return toasts.post(
            Toast(
                id = "notification:${notification.packageName}:${notification.key}:${(title to body).hashCode()}",
                title = title,
                body = body,
                origin = ToastOrigin.PHONE,
            ),
        )
    }

    private data class Call(val toastId: String, val wasPlaying: Boolean)
}

data class CalendarEvent(val id: String, val title: String, val startsAtMs: Long)

/** "Stand-up in five minutes". Small numbers are written as words, the way the line is read aloud. */
fun nudgeText(title: String, minutes: Int): String = when {
    minutes <= 0 -> "$title is starting now"
    minutes == 1 -> "$title in one minute"
    else -> "$title in ${NUMBER_WORDS.getOrNull(minutes - 1) ?: minutes.toString()} minutes"
}

/** The events to nudge about now: those starting within [leadMs] that have not begun and were not nudged yet. */
fun dueNudges(events: List<CalendarEvent>, nowMs: Long, leadMs: Long, nudged: Set<String>): List<CalendarEvent> =
    events.filter { it.startsAtMs - leadMs <= nowMs && nowMs < it.startsAtMs && it.nudgeKey() !in nudged }

class CalendarNudges(
    private val toasts: ToastQueue,
    private val clock: WallClock,
    private val settings: StateFlow<PhoneSettings>,
) {
    private val sources = MutableStateFlow<Map<String, List<CalendarEvent>>>(emptyMap())
    private var nudged = setOf<String>()

    /** Replaces what [source] said before, leaving the other calendars' events alone. */
    fun setEvents(source: String, events: List<CalendarEvent>) {
        sources.update { it + (source to events) }
    }

    /** Raises each nudge when its moment comes. It never returns. */
    suspend fun run() {
        combine(sources, settings, ::Pair).collectLatest { (bySource, chosen) ->
            val events = bySource.values.flatten().distinctBy { it.nudgeKey() }
            val leadMs = chosen.nudgeMinutes * MINUTE_MS
            nudged = nudged intersect events.map { it.nudgeKey() }.toSet()
            while (chosen.calendarNudges) {
                val now = clock.nowMs()
                for (event in dueNudges(events, now, leadMs, nudged)) {
                    val minutes = ((event.startsAtMs - now + MINUTE_MS - 1) / MINUTE_MS).toInt()
                    toasts.post(Toast(id = "calendar:${event.nudgeKey()}", title = nudgeText(event.title.take(MAX_TITLE), minutes)))
                    nudged = nudged + event.nudgeKey()
                }
                val next = events.filter { it.startsAtMs > now && it.nudgeKey() !in nudged }.minOfOrNull { it.startsAtMs - leadMs } ?: break
                delay(next - now)
            }
        }
    }
}

private fun CalendarEvent.nudgeKey(): String = "$id@$startsAtMs"

private val NUMBER_WORDS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
private const val INCOMING_CALL = "Incoming call"
private const val CALL_TOAST_MS = 30_000L
private const val MAX_TITLE = 80
private const val MAX_BODY = 200
private const val MAX_NUDGE_MINUTES = 120
private const val MAX_APPS = 200
