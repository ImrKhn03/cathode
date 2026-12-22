package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Group pick, the party queue and quiz night. Each game keeps its own state, and every action answers
 * with that game's shared state plus whatever is for the caller alone.
 */
class PartyFeature(
    player: PartyPlayer,
    suggestions: SuggestionSource,
    questions: QuestionSource,
    scope: CoroutineScope,
    nowMs: () -> Long,
    itemsPerGuest: Int = 3,
) : Feature {
    override val name = "party"

    private val sink = MutableSharedFlow<FeatureEvent>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val pickHost = PickHost(suggestions, player, ::tell)
    private val queueHost = QueueHost(player, itemsPerGuest, ::tell)
    private val quizHost = QuizHost(questions, scope, nowMs, ::tell)

    override val events: Flow<FeatureEvent> get() = sink

    val pick: StateFlow<GroupPick?> get() = pickHost.state
    val queue: StateFlow<PartyQueue> get() = queueHost.state
    val quiz: StateFlow<Quiz?> get() = quizHost.state

    override fun permission(action: String): Permission? = PERMISSIONS[action]

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement =
        when (action.substringBefore('.')) {
            "pick" -> pickHost.call(caller, action, args)
            "queue" -> queueHost.call(caller, action, args)
            "quiz" -> quizHost.call(caller, action, args)
            else -> refuse(ErrorCode.NOT_FOUND, "The party has no $action")
        }

    /** For the TV to call when a remote disconnects, so nobody waits on a vote or a buzz that cannot come. */
    suspend fun remoteLeft(deviceId: String) {
        pickHost.leave(deviceId)
        queueHost.leave(deviceId)
        quizHost.leave(deviceId)
    }

    /** For the TV to call when the queued video on screen finishes by itself. */
    suspend fun queueItemEnded() {
        queueHost.itemEnded()
    }

    private fun tell(data: JsonObject, to: String?) {
        sink.tryEmit(FeatureEvent(data, to))
    }

    private companion object {
        val PERMISSIONS = mapOf(
            "pick.start" to Permission.MANAGE,
            "pick.cancel" to Permission.MANAGE,
            "pick.join" to Permission.SOCIAL,
            "pick.vote" to Permission.SOCIAL,
            "pick.leave" to Permission.SOCIAL,
            "pick.state" to Permission.READ,
            "queue.join" to Permission.SOCIAL,
            "queue.add" to Permission.SOCIAL,
            "queue.voteSkip" to Permission.SOCIAL,
            "queue.withdraw" to Permission.SOCIAL,
            "queue.list" to Permission.READ,
            "queue.remove" to Permission.MANAGE,
            "queue.move" to Permission.MANAGE,
            "quiz.start" to Permission.MANAGE,
            "quiz.next" to Permission.MANAGE,
            "quiz.end" to Permission.MANAGE,
            "quiz.join" to Permission.SOCIAL,
            "quiz.buzz" to Permission.SOCIAL,
            "quiz.answer" to Permission.SOCIAL,
            "quiz.state" to Permission.READ,
            "quiz.standings" to Permission.READ,
        )
    }
}
