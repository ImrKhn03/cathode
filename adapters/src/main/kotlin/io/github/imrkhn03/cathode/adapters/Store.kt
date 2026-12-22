package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import kotlinx.serialization.Serializable

const val PLAY_STORE_SEARCH = "market://search?q="

data class InstalledApp(val entry: AppEntry, val versionCode: Long)

@Serializable
data class AppSummary(
    val packageName: String,
    val name: String,
    val category: AppCategory,
    val badge: CompatibilityBadge,
    val brandColor: String?,
    val level: Int,
    val installed: Boolean,
)

@Serializable
data class CollectionView(val id: String, val title: String, val apps: List<AppSummary>)

@Serializable
data class AppPage(
    val summary: AppSummary,
    val description: String,
    val install: InstallRoute,
    val installedVersionCode: Long?,
    val update: AppUpdate?,
)

@Serializable
data class AppUpdate(
    val packageName: String,
    val name: String,
    val installedVersionCode: Long,
    val availableVersionCode: Long,
    val versionName: String?,
    val changes: String?,
    val install: InstallRoute,
)

/** [playStoreUri] is set only when the catalogue had nothing, so the same words can be tried there. */
@Serializable
data class StoreSearch(val results: List<AppSummary>, val playStoreUri: String?)

fun Catalogue.storeCollections(installed: List<InstalledApp>): List<CollectionView> {
    val installedPackages = installed.packages()
    return collections.map { collection ->
        CollectionView(
            id = collection.id,
            title = collection.title,
            apps = collection.apps.mapNotNull { find(it)?.summary(installedPackages) },
        )
    }
}

fun Catalogue.appPage(packageName: String, installed: List<InstalledApp>): AppPage? {
    val adapter = find(packageName) ?: return null
    val listing = adapter.store ?: return null
    val versions = installed.associate { it.entry.packageName to it.versionCode }
    return AppPage(
        summary = checkNotNull(adapter.summary(versions.keys)),
        description = listing.description,
        install = listing.install,
        installedVersionCode = adapter.packages.firstNotNullOfOrNull(versions::get),
        update = adapter.updateOver(versions),
    )
}

fun Catalogue.searchStore(query: String, installed: List<InstalledApp>): StoreSearch {
    val spoken = query.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (spoken.isEmpty()) return StoreSearch(emptyList(), playStoreUri = null)
    val words = spoken.map { it.lowercase() }
    val installedPackages = installed.packages()
    val results = listed
        .mapNotNull { adapter -> adapter.searchRank(words, words.joinToString(" "))?.let { it to adapter } }
        .sortedBy { it.first }
        .mapNotNull { it.second.summary(installedPackages) }
    val playStoreUri = if (results.isEmpty()) PLAY_STORE_SEARCH + percentEncode(spoken.joinToString(" ")) else null
    return StoreSearch(results, playStoreUri)
}

/** The Play Store keeps its own apps current, so only apps installed from an APK are compared. */
fun Catalogue.storeUpdates(installed: List<InstalledApp>): List<AppUpdate> {
    val versions = installed.associate { it.entry.packageName to it.versionCode }
    return listed.mapNotNull { it.updateOver(versions) }
}

private fun List<InstalledApp>.packages(): Set<String> = mapTo(HashSet()) { it.entry.packageName }

private fun AppAdapter.summary(installedPackages: Set<String>): AppSummary? = store?.let {
    AppSummary(
        packageName = packageName,
        name = name,
        category = category,
        badge = it.badge,
        brandColor = brandColor,
        level = level.number,
        installed = packages.any(installedPackages::contains),
    )
}

private fun AppAdapter.updateOver(versions: Map<String, Long>): AppUpdate? {
    val listing = store ?: return null
    if (listing.install !is InstallRoute.DirectApk) return null
    val available = listing.versionCode ?: return null
    val current = versions[packageName] ?: return null
    if (available <= current) return null
    return AppUpdate(packageName, name, current, available, listing.versionName, listing.changes, listing.install)
}

private fun AppAdapter.searchRank(words: List<String>, phrase: String): Int? {
    val title = name.lowercase()
    val aliases = voiceAliases.map { it.lowercase() }
    val everything = (listOf(title, store?.description.orEmpty().lowercase(), category.name.lowercase()) + aliases).joinToString(" ")
    return when {
        words.any { it !in everything } -> null
        title.startsWith(phrase) -> 0
        phrase in title -> 1
        aliases.any { phrase in it } -> 2
        else -> 3
    }
}
