package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class SecondFeature(
    private val watching: WatchingSource,
    private val sources: SecondScreenSources,
    private val assistant: ShowAssistant,
) : Feature {
    override val name = "second"

    private val mutex = Mutex()
    private var kept: Pair<Watching, SecondScreen>? = null

    override fun permission(action: String): Permission? = when (action) {
        "content", "ask" -> Permission.READ
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement {
        val now = watching.current() ?: refuse(ErrorCode.NOT_FOUND, "Nothing is playing")
        return when (action) {
            "content" -> wire(content(now))
            "ask" -> {
                val question = ShowQuestion(args.text("question", MAX_QUESTION), now)
                buildJsonObject {
                    put("answer", assistant.answer(question))
                    put("about", SocialJson.encodeToJsonElement(Watching.serializer(), now))
                }
            }
            else -> refuse(ErrorCode.NOT_FOUND, "The second screen has no $action")
        }
    }

    /** Credits, trivia and lyrics are fetched once per title. A scorecard is live, so it is fetched every time. */
    suspend fun content(now: Watching): SecondScreen = mutex.withLock {
        val show = now.copy(positionMs = 0, durationMs = null)
        val settled = kept?.takeIf { it.first == show }?.second ?: SecondScreen(
            watching = show,
            credits = sources.credits.credits(show),
            trivia = sources.trivia.trivia(show),
            lyrics = sources.lyrics.lrc(show)?.let(::parseLrc)?.takeIf { it.lines.isNotEmpty() },
        ).also { kept = show to it }
        settled.copy(watching = now, scorecard = sources.scorecard.scorecard(now))
    }

    private fun wire(screen: SecondScreen): JsonObject = buildJsonObject {
        put("watching", SocialJson.encodeToJsonElement(Watching.serializer(), screen.watching))
        screen.credits?.let { put("credits", SocialJson.encodeToJsonElement(Credits.serializer(), it)) }
        put("trivia", JsonArray(screen.trivia.map { JsonPrimitive(it) }))
        screen.lyrics?.let { lyrics ->
            put(
                "lyrics",
                buildJsonObject {
                    put("lines", SocialJson.encodeToJsonElement(LINES, lyrics.lines))
                    put("current", lyrics.indexAt(screen.watching.positionMs))
                },
            )
        }
        screen.scorecard?.let { put("scorecard", SocialJson.encodeToJsonElement(Scorecard.serializer(), it)) }
    }

    private companion object {
        const val MAX_QUESTION = 500
        val LINES = ListSerializer(LyricLine.serializer())
    }
}
