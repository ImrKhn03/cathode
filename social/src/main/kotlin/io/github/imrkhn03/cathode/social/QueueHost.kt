package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.pairing.allows
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class QueueHost(
    private val player: PartyPlayer,
    private val itemsPerGuest: Int,
    private val tell: (data: JsonObject, to: String?) -> Unit,
) {
    private val mutex = Mutex()
    val state = MutableStateFlow(PartyQueue())

    suspend fun call(caller: Caller, action: String, args: JsonObject): JsonObject = mutex.withLock {
        val queue = state.value
        when (action) {
            "queue.join" -> apply(queue.join(caller.deviceId))
            "queue.add" -> add(caller, args)
            "queue.voteSkip" -> {
                if (queue.current == null) refuse(ErrorCode.UNAVAILABLE, "Nothing from the queue is playing")
                apply(queue.voteSkip(caller.deviceId))
            }
            "queue.list" -> summary(queue)
            "queue.remove" -> apply(queue.remove(item(args).id))
            "queue.withdraw" -> {
                val item = item(args)
                if (item.by != caller.deviceId) refuse(ErrorCode.FORBIDDEN, "That video is not yours to remove")
                apply(queue.remove(item.id))
            }
            "queue.move" -> apply(queue.move(item(args).id, args.number("to", 0..MAX_POSITION)))
            else -> refuse(ErrorCode.NOT_FOUND, "The party has no $action")
        }
    }

    suspend fun leave(deviceId: String) = mutex.withLock { apply(state.value.leave(deviceId)) }

    suspend fun itemEnded() = mutex.withLock { apply(state.value.advance()) }

    private suspend fun add(caller: Caller, args: JsonObject): JsonObject {
        val link = WebLink.parse(args.text("link", MAX_LINK)) ?: bad("Only web links can be queued")
        val title = args.text("title", MAX_TITLE)
        val limit = itemsPerGuest.takeUnless { caller.role.allows(Permission.MANAGE) }
        return when (val result = state.value.add(caller.deviceId, caller.name, link, title, limit)) {
            is AddResult.Added -> apply(result.queue) { put("item", wire(result.item)) }
            is AddResult.Duplicate -> bad("${result.existing.title} is already in the queue")
            is AddResult.LimitReached -> refuse(ErrorCode.UNAVAILABLE, "You already have ${result.limit} videos waiting")
        }
    }

    private fun item(args: JsonObject): QueueItem =
        state.value.find(args.number("id", 1..Int.MAX_VALUE)) ?: refuse(ErrorCode.NOT_FOUND, "That video is not in the queue")

    private suspend fun apply(next: PartyQueue, extra: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        val before = state.value
        state.value = next
        if (next != before) tell(summary(next), null)
        if (next.current?.id != before.current?.id) {
            val now = next.current
            if (now == null) player.stop() else player.play(now.link.url, now.title)
        }
        return summary(next, extra)
    }

    private fun summary(queue: PartyQueue, extra: JsonObjectBuilder.() -> Unit = {}): JsonObject = event("queue.state") {
        queue.current?.let { put("current", wire(it)) }
        put("upcoming", buildJsonArray { queue.upcoming.forEach { add(wire(it)) } })
        put("skipVotes", queue.skipVotes.size)
        put("skipVotesNeeded", queue.skipVotesNeeded)
        put("active", queue.active.size)
        extra()
    }

    private fun wire(item: QueueItem): JsonObject = buildJsonObject {
        put("id", item.id)
        put("title", item.title)
        put("link", item.link.url)
        put("by", item.by)
        put("byName", item.byName)
    }

    private companion object {
        const val MAX_LINK = 2048
        const val MAX_TITLE = 200
        const val MAX_POSITION = 10_000
    }
}
