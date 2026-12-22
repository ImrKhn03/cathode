package io.github.imrkhn03.cathode.remote

import android.content.Context
import androidx.core.content.edit

enum class PadMode(val title: String) { BUTTONS("Buttons"), TOUCHPAD("Touchpad"), SWIPE("Swipe") }

/** How this phone behaves as a remote. Each of the sharing switches is off until its owner turns it on. */
class RemotePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("remote", Context.MODE_PRIVATE)

    var padMode: PadMode
        get() = PadMode.entries.firstOrNull { it.name == prefs.getString(PAD, null) } ?: PadMode.BUTTONS
        set(value) = prefs.edit { putString(PAD, value.name) }

    /** Stay connected with the app closed, for lock-screen controls and for sound that keeps playing. */
    var background: Boolean
        get() = prefs.getBoolean(BACKGROUND, true)
        set(value) = prefs.edit { putBoolean(BACKGROUND, value) }

    var shareCalls: Boolean
        get() = prefs.getBoolean(CALLS, false)
        set(value) = prefs.edit { putBoolean(CALLS, value) }

    var shareNotifications: Boolean
        get() = prefs.getBoolean(NOTIFICATIONS, false)
        set(value) = prefs.edit { putBoolean(NOTIFICATIONS, value) }

    var shareCalendar: Boolean
        get() = prefs.getBoolean(CALENDAR, false)
        set(value) = prefs.edit { putBoolean(CALENDAR, value) }

    /** Android lets an app ask for a permission only a couple of times, so the notification question is asked once. */
    var askedToNotify: Boolean
        get() = prefs.getBoolean(ASKED_TO_NOTIFY, false)
        set(value) = prefs.edit { putBoolean(ASKED_TO_NOTIFY, value) }

    /** Whether anything this phone tells the TV needs the link kept while the app is closed. */
    val sharing: Boolean get() = shareCalls || shareNotifications || shareCalendar

    private companion object {
        const val PAD = "pad"
        const val BACKGROUND = "background"
        const val CALLS = "calls"
        const val NOTIFICATIONS = "notifications"
        const val CALENDAR = "calendar"
        const val ASKED_TO_NOTIFY = "askedToNotify"
    }
}
