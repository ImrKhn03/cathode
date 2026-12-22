package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.BlobStore
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
data class WatchlistItem(val title: TitleSummary, val addedAtMs: Long)

/** A title already on the list keeps its place. A new one goes to the front. */
fun List<WatchlistItem>.adding(item: WatchlistItem): List<WatchlistItem> =
    if (any { it.title.id == item.title.id }) this else listOf(item) + this

fun List<WatchlistItem>.removing(id: TitleId): List<WatchlistItem> = filterNot { it.title.id == id }

/** [toIndex] past the end means last. An unknown title or a negative index changes nothing. */
fun List<WatchlistItem>.moving(id: TitleId, toIndex: Int): List<WatchlistItem> {
    val item = firstOrNull { it.title.id == id } ?: return this
    if (toIndex < 0) return this
    val rest = this - item
    return rest.take(toIndex) + item + rest.drop(toIndex)
}

/** One list per profile, whatever service each title plays on. */
class Watchlists(store: BlobStore) {
    private val lists = PerProfile(store, ListSerializer(WatchlistItem.serializer()), emptyList())

    val all: StateFlow<Map<String, List<WatchlistItem>>> get() = lists.all

    fun list(profileId: String): List<WatchlistItem> = lists[profileId]

    fun contains(profileId: String, id: TitleId): Boolean = lists[profileId].any { it.title.id == id }

    /** False when the title was already there. */
    fun add(profileId: String, title: TitleSummary, nowMs: Long): Boolean =
        lists.update(profileId) { it.adding(WatchlistItem(title, nowMs)) }

    /** False when the title was not there. */
    fun remove(profileId: String, id: TitleId): Boolean = lists.update(profileId) { it.removing(id) }

    fun move(profileId: String, id: TitleId, toIndex: Int) {
        lists.update(profileId) { it.moving(id, toIndex) }
    }

    fun forget(profileId: String) = lists.forget(profileId)

    internal fun saved(): Map<String, List<WatchlistItem>> = lists.saved()

    internal fun restore(saved: Map<String, List<WatchlistItem>>) =
        lists.restore(saved.mapValues { (_, items) -> items.distinctBy { it.title.id } })
}
