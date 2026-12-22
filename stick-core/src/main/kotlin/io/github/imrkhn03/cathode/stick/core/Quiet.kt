package io.github.imrkhn03.cathode.stick.core

/** One app's standing on the notification permission. [fixed] means a policy already decided it, so its owner's choice stands. */
data class NotifyStanding(val packageName: String, val requested: Boolean, val granted: Boolean, val fixed: Boolean)

/**
 * The apps whose "Allow notifications?" question the TV answers with no in advance, so it never appears on the screen.
 * Apps already allowed are left alone: taking a granted permission back stops the app, and Do Not Disturb hides them anyway.
 */
fun appsToQuiet(apps: List<NotifyStanding>, self: String): List<String> =
    apps.filter { it.requested && !it.granted && !it.fixed && it.packageName != self }.map { it.packageName }
