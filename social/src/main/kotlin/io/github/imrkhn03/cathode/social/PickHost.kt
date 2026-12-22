package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class PickHost(
    private val suggestions: SuggestionSource,
    private val player: PartyPlayer,
    private val tell: (data: JsonObject, to: String?) -> Unit,
) {
    private val mutex = Mutex()

    /** A finished pick stays here with its outcome until the next one starts or it is cancelled. */
    val state = MutableStateFlow<GroupPick?>(null)

    private val open: GroupPick? get() = state.value?.takeIf { it.outcome() == null }

    suspend fun call(caller: Caller, action: String, args: JsonObject): JsonObject = mutex.withLock {
        when (action) {
            "pick.start" -> start(caller, args)
            "pick.join" -> {
                val joined = running().join(caller.deviceId, caller.name)
                settle(joined)
                dealTo(caller.deviceId, joined)
            }
            "pick.vote" -> vote(caller, args)
            "pick.leave" -> settle(running().leave(caller.deviceId))
            "pick.cancel" -> {
                running()
                state.value = null
                event("pick.state") {
                    put("open", false)
                    put("outcome", "cancelled")
                }.also { tell(it, null) }
            }
            "pick.state" -> state.value?.let { pick -> summary(pick) { dealt(pick, caller.deviceId) } }
                ?: event("pick.state") { put("open", false) }
            else -> refuse(ErrorCode.NOT_FOUND, "The party has no $action")
        }
    }

    suspend fun leave(deviceId: String) = mutex.withLock {
        open?.takeIf { deviceId in it.members }?.let { settle(it.leave(deviceId)) }
    }

    private suspend fun start(caller: Caller, args: JsonObject): JsonObject {
        if (open != null) refuse(ErrorCode.UNAVAILABLE, "A group pick is already running")
        val hint = args.optionalText("hint", MAX_HINT)
        val count = args.optionalNumber("count", 2..MAX_TITLES) ?: DEFAULT_TITLES
        val titles = suggestions.suggestions(hint, count).distinctBy { it.id }.take(count)
        if (titles.isEmpty()) refuse(ErrorCode.UNAVAILABLE, "Nothing to suggest right now")
        val pick = GroupPick(titles).join(caller.deviceId, caller.name)
        settle(pick)
        return dealTo(caller.deviceId, pick)
    }

    private suspend fun vote(caller: Caller, args: JsonObject): JsonObject {
        val pick = running()
        if (caller.deviceId !in pick.members) bad("Join the group pick first")
        val title = args.text("title", MAX_ID)
        if (pick.titles.none { it.id == title }) bad("That title is not in this pick")
        val voted = pick.vote(caller.deviceId, title, args.flag("yes"))
        settle(voted)
        return summary(voted) { dealt(voted, caller.deviceId) }
    }

    private fun running(): GroupPick = open ?: refuse(ErrorCode.NOT_FOUND, "No group pick is running")

    private suspend fun settle(pick: GroupPick): JsonObject {
        state.value = pick
        val shared = summary(pick)
        tell(shared, null)
        pick.outcome()?.winner?.let { player.play(it.uri, it.title) }
        return shared
    }

    private fun dealTo(deviceId: String, pick: GroupPick): JsonObject {
        tell(event("pick.deck") { dealt(pick, deviceId) }, deviceId)
        return summary(pick) { dealt(pick, deviceId) }
    }

    private fun JsonObjectBuilder.dealt(pick: GroupPick, deviceId: String) {
        if (deviceId in pick.members) put("deck", SocialJson.encodeToJsonElement(TITLES, pick.deck(deviceId)))
    }

    private fun summary(pick: GroupPick, extra: JsonObjectBuilder.() -> Unit = {}): JsonObject = event("pick.state") {
        val outcome = pick.outcome()
        put("open", outcome == null)
        put("titles", pick.titles.size)
        put(
            "members",
            buildJsonArray {
                pick.members.forEach { (id, name) ->
                    add(
                        buildJsonObject {
                            put("id", id)
                            put("name", name)
                            put("left", pick.deck(id).size)
                        },
                    )
                }
            },
        )
        when (outcome) {
            is PickOutcome.Match -> put("outcome", "match")
            is PickOutcome.MostLiked -> {
                put("outcome", "most_liked")
                put("yes", outcome.yes)
            }
            PickOutcome.NoMatch -> put("outcome", "no_match")
            PickOutcome.Abandoned -> put("outcome", "abandoned")
            null -> Unit
        }
        outcome?.winner?.let { put("winner", SocialJson.encodeToJsonElement(PickTitle.serializer(), it)) }
        extra()
    }

    private companion object {
        const val MAX_HINT = 120
        const val MAX_ID = 128
        const val MAX_TITLES = 50
        const val DEFAULT_TITLES = 20
        val TITLES = ListSerializer(PickTitle.serializer())
    }
}
