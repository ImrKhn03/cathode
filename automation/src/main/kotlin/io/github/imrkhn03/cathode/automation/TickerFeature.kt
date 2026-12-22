package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class TickerFeature(
    private val settings: Stored<TickerSettings>,
    private val watcher: ScoreWatcher,
    private val toasts: ToastQueue,
) : Feature {
    override val name = "ticker"

    override val events: Flow<FeatureEvent> = merge(
        settings.value.map { it.teams }.distinctUntilChanged().drop(1).map { changed("teams", "teams", teamsJson(it)) },
        watcher.matches.drop(1).map { changed("matches", "matches", matchesJson(it)) },
        toasts.current.drop(1).map { changed("toast", "toast", toastJson(it)) },
    )

    override fun permission(action: String): Permission? = when (action) {
        "matches" -> Permission.READ
        "follow", "unfollow" -> Permission.MANAGE
        "toast.dismiss" -> Permission.NAVIGATE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        "matches" -> buildJsonObject {
            put("teams", teamsJson(settings.value.value.teams))
            put("matches", matchesJson(watcher.matches.value))
            put("toast", toastJson(toasts.current.value))
        }
        "follow" -> teamsAfter { it.following(team(args)) }
        "unfollow" -> teamsAfter { it.unfollowing(team(args)) }
        "toast.dismiss" -> buildJsonObject { put("dismissed", toasts.dismiss(args.optionalString("id"))) }
        else -> throw FeatureException(ErrorCode.NOT_FOUND, "ticker has no $action")
    }

    private fun team(args: JsonObject): String = args.string("team").trim().ifEmpty { throw badRequest("team is missing") }

    private fun teamsAfter(change: (TickerSettings) -> TickerSettings): JsonElement {
        val saved = try {
            settings.update(change)
        } catch (e: IllegalArgumentException) {
            throw badRequest(e.message.orEmpty())
        }
        return buildJsonObject { put("teams", teamsJson(saved.teams)) }
    }

    private fun teamsJson(teams: List<String>): JsonElement = JsonArray(teams.map(::JsonPrimitive))

    private fun matchesJson(matches: List<Match>): JsonElement = AutomationJson.encodeToJsonElement(ListSerializer(Match.serializer()), matches)

    private fun toastJson(toast: Toast?): JsonElement = AutomationJson.encodeToJsonElement(Toast.serializer().nullable, toast)
}
