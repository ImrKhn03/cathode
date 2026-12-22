package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Every action works on the profile in use on the TV. A restore replaces the profiles, so it takes the
 * PIN whenever one is set.
 */
class LibraryFeature(private val library: Library) : Feature {
    override val name = "library"

    override val events: Flow<FeatureEvent> = merge(
        library.watchlists.all.drop(1).map { changed("watchlist") },
        library.layouts.all.drop(1).map { changed("homeRows") },
    )

    override fun permission(action: String): Permission? = when (action) {
        "search", "title", "season", "trending", "watchlist", "continueWatching", "homeRows", "stats" -> Permission.READ
        "watchlistAdd", "watchlistRemove", "watchlistMove", "setHomeRows" -> Permission.LAUNCH
        "exportBackup", "importBackup" -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement =
        try {
            answer(action, args)
        } catch (e: TitleSourceException) {
            refuse(
                when (e.failure) {
                    TitleFailure.NOT_FOUND -> ErrorCode.NOT_FOUND
                    else -> ErrorCode.UNAVAILABLE
                },
                e.message.orEmpty(),
            )
        }

    private suspend fun answer(action: String, args: JsonObject): JsonElement {
        val profileId = library.profiles.current.id
        return when (action) {
            "search" -> encode(SearchOutcome.serializer(), library.search.search(args.text("query")))
            "title" -> encode(TitlePage.serializer(), library.titlePage(args.titleId(), args.region()))
            "season" -> {
                val id = args.titleId().takeIf { it.kind == TitleKind.SHOW } ?: bad("Only a show has seasons")
                encode(Season.serializer(), library.titles.season(id.id, args.int("season", 0..MAX_SEASON)))
            }
            "trending" -> buildJsonObject {
                put("titles", encode(ListSerializer(TitleSummary.serializer()), library.titles.trending()))
            }
            "watchlist" -> watchlist(profileId)
            "watchlistAdd" -> {
                val added = library.addToWatchlist(args.titleId())
                JsonObject(watchlist(profileId) + ("added" to JsonPrimitive(added)))
            }
            "watchlistRemove" -> {
                if (!library.watchlists.remove(profileId, args.titleId())) notOnList()
                watchlist(profileId)
            }
            "watchlistMove" -> {
                val id = args.titleId()
                if (!library.watchlists.contains(profileId, id)) notOnList()
                library.watchlists.move(profileId, id, args.int("to", 0..Int.MAX_VALUE))
                watchlist(profileId)
            }
            "continueWatching" -> buildJsonObject {
                put("items", encode(ListSerializer(ContinueWatching.serializer()), library.history.continueWatching(profileId)))
            }
            "homeRows" -> homeRows(profileId)
            "setHomeRows" -> {
                library.layouts.set(profileId, HomeLayout.of(rows(args)))
                homeRows(profileId)
            }
            "stats" -> buildJsonObject {
                val weeks = args.optionalInt("weeks", 1..MAX_WEEKS_KEPT) ?: ViewingHistory.DEFAULT_STATS_WEEKS
                put("weeks", encode(ListSerializer(WeekStats.serializer()), library.history.weeklyStats(weeks)))
            }
            "exportBackup" -> {
                library.profiles.requireParent(args)
                buildJsonObject { put("backup", library.backup.export()) }
            }
            "importBackup" -> {
                val document = args["backup"] as? JsonObject ?: bad("backup is required")
                requirePassed(library.profiles.checkPin(args.pin()))
                when (val result = library.backup.import(document)) {
                    is ImportResult.Refused -> bad(result.reason)
                    is ImportResult.Imported -> buildJsonObject {
                        put("profiles", result.profiles)
                        put("settings", names(result.settings))
                        put("ignoredSettings", names(result.ignoredSettings))
                    }
                }
            }
            else -> refuse(ErrorCode.NOT_FOUND, "library has no $action")
        }
    }

    private fun watchlist(profileId: String): JsonObject = buildJsonObject {
        put("items", encode(ListSerializer(WatchlistItem.serializer()), library.watchlists.list(profileId)))
    }

    private fun homeRows(profileId: String): JsonObject = buildJsonObject {
        put(
            "rows",
            buildJsonArray {
                library.layouts.layout(profileId).rows.forEach { row ->
                    add(
                        buildJsonObject {
                            put("kind", row.kind.name)
                            put("title", row.kind.title)
                            put("hidden", row.hidden)
                            put("pinned", row.pinned)
                        },
                    )
                }
            },
        )
    }

    private fun rows(args: JsonObject): List<HomeRow> {
        val listed = args.optionalList("rows", HomeRowKind.entries.size) ?: bad("rows is required")
        val rows = listed.map { element ->
            val row = element as? JsonObject ?: bad("Each row must be an object")
            val name = row.text("kind")
            HomeRow(
                kind = HomeRowKind.entries.firstOrNull { it.name == name } ?: bad("There is no home row called $name"),
                hidden = row.optionalFlag("hidden") ?: false,
                pinned = row.optionalFlag("pinned") ?: false,
            )
        }
        if (rows.distinctBy { it.kind }.size != rows.size) bad("A home row is listed twice")
        return rows
    }

    private fun JsonObject.region(): String {
        val region = optionalText("region") ?: return DEFAULT_REGION
        if (region.length != 2 || !region.all { it in 'A'..'Z' || it in 'a'..'z' }) bad("region must be a two-letter country code")
        return region.uppercase()
    }

    private fun notOnList(): Nothing = refuse(ErrorCode.NOT_FOUND, "That title is not on the watchlist")

    private fun names(values: Set<String>): JsonArray = JsonArray(values.sorted().map(::JsonPrimitive))

    private fun changed(what: String) = FeatureEvent(buildJsonObject { put("changed", what) })

    private companion object {
        const val MAX_SEASON = 1000
    }
}
