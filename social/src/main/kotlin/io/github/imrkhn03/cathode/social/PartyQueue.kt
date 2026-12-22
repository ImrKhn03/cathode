package io.github.imrkhn03.cathode.social

interface PartyPlayer {
    suspend fun play(uri: String, title: String)

    suspend fun stop()
}

data class QueueItem(val id: Int, val link: WebLink, val title: String, val by: String, val byName: String)

sealed interface AddResult {
    data class Added(val queue: PartyQueue, val item: QueueItem) : AddResult

    data class Duplicate(val existing: QueueItem) : AddResult

    data class LimitReached(val limit: Int) : AddResult
}

/**
 * [upcoming] is in play order. A new video goes in by turns: a guest's second video waits behind every
 * other guest's first, and the video on screen counts as its owner's turn.
 */
data class PartyQueue(
    val current: QueueItem? = null,
    val upcoming: List<QueueItem> = emptyList(),
    val active: Set<String> = emptySet(),
    val skipVotes: Set<String> = emptySet(),
    val nextId: Int = 1,
) {
    val skipVotesNeeded: Int get() = active.size / 2 + 1

    fun join(deviceId: String): PartyQueue = copy(active = active + deviceId)

    fun leave(deviceId: String): PartyQueue =
        copy(active = active - deviceId, skipVotes = skipVotes - deviceId).skippedIfVotedOut()

    /** [limit] caps how many videos this guest may have waiting. Null means no cap. */
    fun add(deviceId: String, name: String, link: WebLink, title: String, limit: Int?): AddResult {
        (listOfNotNull(current) + upcoming).firstOrNull { it.link.key == link.key }?.let { return AddResult.Duplicate(it) }
        if (limit != null && upcoming.count { it.by == deviceId } >= limit) return AddResult.LimitReached(limit)
        val item = QueueItem(nextId, link, title, deviceId, name)
        val joined = copy(active = active + deviceId, nextId = nextId + 1)
        val queued = if (current == null) joined.copy(current = item) else joined.copy(upcoming = insertedByTurn(item))
        return AddResult.Added(queued, item)
    }

    fun voteSkip(deviceId: String): PartyQueue =
        if (current == null) this else copy(active = active + deviceId, skipVotes = skipVotes + deviceId).skippedIfVotedOut()

    fun advance(): PartyQueue = copy(current = upcoming.firstOrNull(), upcoming = upcoming.drop(1), skipVotes = emptySet())

    fun remove(itemId: Int): PartyQueue =
        if (current?.id == itemId) advance() else copy(upcoming = upcoming.filterNot { it.id == itemId })

    fun move(itemId: Int, to: Int): PartyQueue {
        val item = upcoming.firstOrNull { it.id == itemId } ?: return this
        val rest = upcoming - item
        val at = to.coerceIn(0, rest.size)
        return copy(upcoming = rest.take(at) + item + rest.drop(at))
    }

    fun find(itemId: Int): QueueItem? = (listOfNotNull(current) + upcoming).firstOrNull { it.id == itemId }

    private fun skippedIfVotedOut(): PartyQueue =
        if (current != null && skipVotes.size >= skipVotesNeeded) advance() else this

    private fun insertedByTurn(item: QueueItem): List<QueueItem> {
        val turns = turns()
        val turn = (if (current?.by == item.by) 1 else 0) + upcoming.count { it.by == item.by } + 1
        val afterOwn = upcoming.indexOfLast { it.by == item.by } + 1
        val at = (afterOwn until upcoming.size).firstOrNull { turns[it] > turn } ?: upcoming.size
        return upcoming.take(at) + item + upcoming.drop(at)
    }

    private fun turns(): List<Int> {
        val taken = mutableMapOf<String, Int>()
        current?.let { taken[it.by] = 1 }
        return upcoming.map { item -> (taken.getOrDefault(item.by, 0) + 1).also { taken[item.by] = it } }
    }
}
