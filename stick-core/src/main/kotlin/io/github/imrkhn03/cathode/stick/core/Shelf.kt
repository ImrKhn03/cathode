package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry

/** What the home screen remembers about apps: what was opened last, what is pinned, what is hidden. */
data class ShelfPrefs(
    val recents: List<String> = emptyList(),
    val pinned: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
) {
    fun launched(packageName: String): ShelfPrefs =
        copy(recents = (listOf(packageName) + (recents - packageName)).take(MAX_RECENTS))

    fun pinToggled(packageName: String): ShelfPrefs =
        copy(pinned = if (packageName in pinned) pinned - packageName else pinned + packageName)

    fun hiddenToggled(packageName: String): ShelfPrefs =
        if (packageName in hidden) {
            copy(hidden = hidden - packageName)
        } else {
            copy(hidden = hidden + packageName, pinned = pinned - packageName, recents = recents - packageName)
        }

    /** Moves a pinned app [by] places along the favourites row; it stops at either end. */
    fun moved(packageName: String, by: Int): ShelfPrefs {
        val from = pinned.indexOf(packageName)
        if (from < 0) return this
        val to = (from + by).coerceIn(0, pinned.lastIndex)
        return copy(pinned = pinned.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun removed(packageName: String): ShelfPrefs =
        copy(recents = recents - packageName, pinned = pinned - packageName, hidden = hidden - packageName)
}

fun shownApps(apps: List<AppEntry>, prefs: ShelfPrefs): List<AppEntry> = apps.filter { it.packageName !in prefs.hidden }

fun recentApps(apps: List<AppEntry>, prefs: ShelfPrefs): List<AppEntry> {
    val installed = shownApps(apps, prefs).associateBy { it.packageName }
    return prefs.recents.mapNotNull { installed[it] }
}

/** The favourites row: what the household pinned, or streaming and music apps until they pin something. */
fun favouriteApps(apps: List<AppEntry>, prefs: ShelfPrefs): List<AppEntry> {
    val shown = shownApps(apps, prefs)
    val installed = shown.associateBy { it.packageName }
    val pinned = prefs.pinned.mapNotNull { installed[it] }
    if (pinned.isNotEmpty()) return pinned
    return (shown.filter { it.category == AppCategory.STREAMING } + shown.filter { it.category == AppCategory.MUSIC })
        .take(DEFAULT_FAVOURITES)
}

private const val MAX_RECENTS = 12
private const val DEFAULT_FAVOURITES = 10
