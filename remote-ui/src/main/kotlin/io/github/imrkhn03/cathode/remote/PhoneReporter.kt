package io.github.imrkhn03.cathode.remote

import android.Manifest
import android.app.Notification
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.provider.CalendarContract
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import io.github.imrkhn03.cathode.remote.client.CallResult
import io.github.imrkhn03.cathode.remote.client.Connection
import io.github.imrkhn03.cathode.remote.client.RemoteController
import io.github.imrkhn03.cathode.remote.client.TvPhoneSettings
import io.github.imrkhn03.cathode.remote.client.tvPhoneSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Tells the connected TV what its owner asked this phone to share: that a call is on, a notification from a
 * chosen app, and the next day's calendar. Nothing is sent for a switch that is off on this phone, and the
 * TV drops whatever its own settings do not ask for.
 */
class PhoneReporter(
    private val context: Context,
    private val controller: RemoteController,
    private val prefs: RemotePrefs,
    private val scope: CoroutineScope,
) {
    private val onTv = MutableStateFlow<TvPhoneSettings?>(null)

    /** What the connected TV does with these reports, or null before it has said. */
    val tvSettings: StateFlow<TvPhoneSettings?> = onTv.asStateFlow()

    fun learned(settings: TvPhoneSettings) {
        onTv.value = settings
    }

    suspend fun run() {
        controller.connection.map { it is Connection.Connected }.distinctUntilChanged().collectLatest { connected ->
            onTv.value = null
            if (!connected) return@collectLatest
            coroutineScope {
                launch { (controller.call("phone", "settings.get") as? CallResult.Ok)?.data?.let(::tvPhoneSettings)?.let(::learned) }
                launch {
                    var told = false
                    onCall().collect { busy ->
                        if (busy == told || !prefs.shareCalls) return@collect
                        told = busy
                        controller.call("phone", if (busy) "call.started" else "call.ended")
                    }
                }
                launch {
                    while (true) {
                        if (prefs.shareCalendar) sendCalendar()
                        delay(CALENDAR_EVERY_MS)
                    }
                }
            }
        }
    }

    /** Sends the next day's events now, or an empty list to take this phone's events off the TV. */
    suspend fun sendCalendar(clear: Boolean = false) {
        val events = if (clear) emptyList() else withContext(Dispatchers.IO) { upcoming(System.currentTimeMillis()) } ?: return
        controller.call("phone", "calendar", JsonObject(mapOf("events" to JsonArray(events))))
    }

    fun relay(posted: StatusBarNotification) {
        if (!prefs.shareNotifications || posted.isOngoing || posted.packageName == context.packageName) return
        if (posted.packageName !in onTv.value?.notificationApps.orEmpty()) return
        val notification = posted.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 || notification.visibility == Notification.VISIBILITY_SECRET) return
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() } ?: return
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }
        scope.launch {
            controller.call(
                "phone",
                "notification",
                JsonObject(
                    buildMap {
                        put("packageName", JsonPrimitive(posted.packageName))
                        put("key", JsonPrimitive(posted.key))
                        put("title", JsonPrimitive(title.take(MAX_TEXT)))
                        if (text != null) put("text", JsonPrimitive(text.take(MAX_TEXT)))
                    },
                ),
            )
        }
    }

    /**
     * Whether this phone is ringing or on a call. Newer Android says so through the sound mode, which also
     * covers calls in chat apps and needs no permission.
     */
    private fun onCall(): Flow<Boolean> = callbackFlow {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val audio = context.getSystemService(AudioManager::class.java)
            val listener = AudioManager.OnModeChangedListener { trySend(it in CALL_MODES) }
            audio.addOnModeChangedListener(context.mainExecutor, listener)
            trySend(audio.mode in CALL_MODES)
            awaitClose { audio.removeOnModeChangedListener(listener) }
        } else {
            val telephony = context.getSystemService(TelephonyManager::class.java)
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Deprecated("Replaced by TelephonyCallback, which this branch is too old for")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    trySend(state != TelephonyManager.CALL_STATE_IDLE)
                }
            }
            @Suppress("DEPRECATION")
            telephony.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
            @Suppress("DEPRECATION")
            awaitClose { telephony.listen(listener, PhoneStateListener.LISTEN_NONE) }
        }
    }.flowOn(Dispatchers.Main).distinctUntilChanged()

    /** Null when the calendar may not be read. */
    private fun upcoming(nowMs: Long): List<JsonObject>? {
        if (!canReadCalendar(context)) return null
        val window = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .also { ContentUris.appendId(it, nowMs) }
            .also { ContentUris.appendId(it, nowMs + DAY_MS) }
            .build()
        val columns = arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY)
        val events = mutableListOf<JsonObject>()
        try {
            context.contentResolver.query(window, columns, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { rows ->
                while (rows.moveToNext() && events.size < MAX_EVENTS) {
                    val title = rows.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                    val begins = rows.getLong(2)
                    if (rows.getInt(3) != 0 || begins < nowMs) continue
                    events += JsonObject(
                        mapOf(
                            "id" to JsonPrimitive("${rows.getLong(0)}@$begins"),
                            "title" to JsonPrimitive(title.take(MAX_TEXT)),
                            "startsAtMs" to JsonPrimitive(begins),
                        ),
                    )
                }
            }
        } catch (_: SecurityException) {
            return null
        }
        return events
    }

    companion object {
        private const val CALENDAR_EVERY_MS = 15 * 60_000L
        private const val DAY_MS = 24 * 60 * 60_000L
        private const val MAX_EVENTS = 50
        private const val MAX_TEXT = 200
        private val CALL_MODES = setOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION)

        fun canReadCalendar(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

        /** Whether this build declares [PhoneNotificationRelay]; the remote-only app does not. */
        fun hasRelay(context: Context): Boolean = try {
            context.packageManager.getServiceInfo(ComponentName(context, PhoneNotificationRelay::class.java), 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

        /** Whether the person has let [PhoneNotificationRelay] see this phone's notifications. */
        fun canSeeNotifications(context: Context): Boolean {
            val relay = ComponentName(context, PhoneNotificationRelay::class.java)
            return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
                .split(':')
                .any { ComponentName.unflattenFromString(it) == relay }
        }
    }
}

/** Passes this phone's notifications to [PhoneReporter], which sends on only those the owner chose. */
class PhoneNotificationRelay : NotificationListenerService() {
    override fun onNotificationPosted(posted: StatusBarNotification) = remote.phone.relay(posted)
}
