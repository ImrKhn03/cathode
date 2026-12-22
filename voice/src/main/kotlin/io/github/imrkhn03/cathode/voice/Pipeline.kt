package io.github.imrkhn03.cathode.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

@Serializable
data class ForecastDay(val day: String, val condition: String, val high: Double, val low: Double)

@Serializable
data class ListItem(val title: String, val detail: String? = null)

@Serializable
sealed interface CardVisual {
    @Serializable
    @SerialName("weather")
    data class Weather(
        val location: String,
        val temperature: Double,
        val unit: String,
        val condition: String,
        val high: Double? = null,
        val low: Double? = null,
        val forecast: List<ForecastDay> = emptyList(),
    ) : CardVisual

    @Serializable
    @SerialName("score")
    data class Score(
        val home: String,
        val away: String,
        val homeScore: String,
        val awayScore: String,
        val status: String? = null,
        val competition: String? = null,
    ) : CardVisual

    @Serializable
    @SerialName("list")
    data class Items(val items: List<ListItem>, val numbered: Boolean = false) : CardVisual
}

@Serializable
data class ReplyCard(val title: String, val body: String = "", val visual: CardVisual? = null, val error: Boolean = false)

/** [speech] is empty when the card should appear without being read out, as for a plain "Paused". */
@Serializable
data class VoiceReply(val card: ReplyCard, val speech: String = "")

@Serializable
sealed interface VoiceProgress {
    @Serializable
    @SerialName("heard")
    data class Heard(val text: String, val final: Boolean) : VoiceProgress

    @Serializable
    @SerialName("thinking")
    data object Thinking : VoiceProgress

    @Serializable
    @SerialName("tool")
    data class CallingTool(val tool: String) : VoiceProgress

    @Serializable
    @SerialName("done")
    data class Done(val reply: VoiceReply) : VoiceProgress

    @Serializable
    @SerialName("cancelled")
    data object Cancelled : VoiceProgress
}

/**
 * Turns what was said into something done and a card to show. Simple commands never leave the device.
 * Everything else goes to the assistant in use, which may call the TV's tools for up to [maxSteps] rounds.
 */
class VoicePipeline(
    private val tv: TvTools,
    private val llm: () -> LlmProvider?,
    private val nowMs: () -> Long,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val appNames: () -> Collection<String> = { emptyList() },
    private val maxSteps: Int = 6,
) {
    private val dispatcher = ToolDispatcher(tv)
    private val events = MutableSharedFlow<VoiceProgress>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val inFlight = AtomicReference<Deferred<VoiceReply?>?>(null)
    private val memory = AtomicReference(Memory())

    val progress: SharedFlow<VoiceProgress> = events.asSharedFlow()

    /** Null when a newer utterance or [cancel] interrupted this one. */
    suspend fun say(text: String): VoiceReply? = utterance { respond(text.trim()) }

    /**
     * Follows one spoken utterance from its first partial transcript, so speaking again interrupts the
     * reply in flight straight away. Null when interrupted or when nothing was said.
     */
    suspend fun listen(transcripts: Flow<Transcript>): VoiceReply? = utterance {
        val said = transcripts
            .onEach { if (it is Transcript.Partial) events.tryEmit(VoiceProgress.Heard(it.text, final = false)) }
            .firstOrNull { it is Transcript.Final }
            ?.text?.trim().orEmpty()
        if (said.isEmpty()) {
            events.tryEmit(VoiceProgress.Cancelled)
            null
        } else {
            respond(said)
        }
    }

    /** True when there was something to stop. */
    fun cancel(): Boolean {
        val running = inFlight.getAndSet(null) ?: return false
        running.cancel()
        events.tryEmit(VoiceProgress.Cancelled)
        return true
    }

    private suspend fun utterance(block: suspend () -> VoiceReply?): VoiceReply? = coroutineScope {
        val run = async(start = CoroutineStart.LAZY) { block() }
        inFlight.getAndSet(run)?.cancelAndJoin()
        try {
            run.await()
        } catch (e: CancellationException) {
            ensureActive()
            null
        } finally {
            inFlight.compareAndSet(run, null)
        }
    }

    private suspend fun respond(text: String): VoiceReply {
        events.tryEmit(VoiceProgress.Heard(text, final = true))
        val intent = parseFastPath(text, appNames())
        val reply = when {
            intent != null -> act(intent)
            else -> when (val provider = llm()) {
                null -> NO_ASSISTANT
                else -> try {
                    converse(text, provider).also { remember(text, it) }
                } catch (e: ProviderException) {
                    trouble(e)
                }
            }
        }
        events.tryEmit(VoiceProgress.Done(reply))
        return reply
    }

    private suspend fun act(intent: VoiceIntent): VoiceReply =
        try {
            tv.perform(intent)
            VoiceReply(ReplyCard(intent.headline()))
        } catch (e: ToolException) {
            failure("Couldn't do that", e.message.orEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure("Couldn't do that", "The TV could not do that.")
        }

    private suspend fun converse(text: String, provider: LlmProvider): VoiceReply {
        var conversation = recalled() + LlmMessage.User("Local time: ${localTime()}\n\n$text")
        repeat(maxSteps) {
            events.tryEmit(VoiceProgress.Thinking)
            val response = provider.complete(LlmRequest(SYSTEM_PROMPT, conversation, ASSISTANT_TOOLS))
            val calls = response.message.toolCalls
            when {
                response.stop == StopReason.REFUSAL -> return failure("Can't help with that", "I can't help with that request.")
                // A reply cut off at the length limit can end in half a tool call, so none of its calls run.
                response.stop == StopReason.MAX_TOKENS && response.message.text.isBlank() ->
                    return failure("Too long", "That answer got too long. Try asking for something shorter.")
                response.stop == StopReason.MAX_TOKENS || calls.isEmpty() -> return answer(text, response.message.text)
            }
            var card: VoiceReply? = null
            val results = calls.map { call ->
                if (call.name.equals(SHOW_CARD.name, ignoreCase = true)) {
                    try {
                        card = readCard(call)
                        ToolResult(call.id, "{\"shown\":true}")
                    } catch (e: BadArguments) {
                        failed(call, ToolFailure.INVALID_ARGUMENTS, "The card is not valid.", e.problems)
                    }
                } else {
                    events.tryEmit(VoiceProgress.CallingTool(call.name))
                    dispatcher.dispatch(call)
                }
            }
            card?.let { return it }
            conversation = conversation + response.message + LlmMessage.ToolResults(results)
        }
        return failure("Couldn't finish", "That took too many steps, so I stopped.")
    }

    private fun readCard(call: ToolCall): VoiceReply {
        val problems = validate(SHOW_CARD.schema, call.arguments)
        if (problems.isNotEmpty()) throw BadArguments(problems)
        val args = call.arguments as JsonObject
        val visual = (args["visual"] as? JsonObject)?.let(::readVisual)
        val body = args.text("body").orEmpty()
        return VoiceReply(ReplyCard(args.text("title")!!, body, visual), args.text("speech") ?: body)
    }

    private fun answer(asked: String, said: String): VoiceReply {
        val body = said.ifBlank { "Done." }
        return VoiceReply(ReplyCard(asked.replaceFirstChar { it.titlecase(Locale.ROOT) }, body), body)
    }

    private fun trouble(e: ProviderException): VoiceReply = failure(
        "Assistant unavailable",
        when (e.failure) {
            ProviderFailure.AUTH -> "The assistant's key was not accepted. Check it in settings."
            ProviderFailure.BILLING -> "The assistant's account needs attention before it can answer."
            ProviderFailure.RATE_LIMITED -> "The assistant is busy. Try again in a moment."
            ProviderFailure.NETWORK -> "I can't reach the assistant. Check the internet connection."
            ProviderFailure.INVALID_REQUEST,
            ProviderFailure.UNAVAILABLE,
            ProviderFailure.MALFORMED_RESPONSE,
            -> "The assistant had a problem. Try again in a moment."
        },
    )

    private fun localTime(): String = TIME_FORMAT.format(Instant.ofEpochMilli(nowMs()).atZone(zone))

    private fun recalled(): List<LlmMessage> {
        val remembered = memory.get()
        if (nowMs() - remembered.atMs > MEMORY_MS) return emptyList()
        return remembered.exchanges.flatMap { (asked, said) -> listOf(LlmMessage.User(asked), LlmMessage.Assistant(said)) }
    }

    private fun remember(asked: String, reply: VoiceReply) {
        val said = reply.speech.ifBlank { reply.card.title }
        val kept = if (nowMs() - memory.get().atMs > MEMORY_MS) emptyList() else memory.get().exchanges
        memory.set(Memory((kept + (asked to said)).takeLast(MEMORY_EXCHANGES), nowMs()))
    }

    private data class Memory(val exchanges: List<Pair<String, String>> = emptyList(), val atMs: Long = 0)

    private companion object {
        const val MEMORY_MS = 3 * 60_000L
        const val MEMORY_EXCHANGES = 4
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH)
        val NO_ASSISTANT = failure(
            "No assistant set up",
            "Choose an AI provider in settings to ask questions. Commands such as pause, volume and open still work.",
        )
    }
}

private fun failure(title: String, message: String) = VoiceReply(ReplyCard(title, message, error = true), message)

private fun VoiceIntent.headline(): String = when (this) {
    VoiceIntent.Pause -> "Paused"
    VoiceIntent.Play -> "Playing"
    is VoiceIntent.VolumeStep -> if (up) "Volume up" else "Volume down"
    is VoiceIntent.SetVolume -> "Volume $percent%"
    is VoiceIntent.Mute -> if (muted) "Muted" else "Unmuted"
    is VoiceIntent.OpenApp -> "Opening $name"
    VoiceIntent.Back -> "Back"
    VoiceIntent.Home -> "Home"
    is VoiceIntent.PowerOff -> if (afterMinutes == 0) "Turning off" else "Turning off in ${span(afterMinutes * 60L)}"
    is VoiceIntent.SeekBy -> "${if (deltaMs < 0) "Back" else "Forward"} ${span(Math.abs(deltaMs) / 1000)}"
    VoiceIntent.Next -> "Next"
    VoiceIntent.Previous -> "Previous"
    is VoiceIntent.Scroll -> "Scrolling ${direction.name.lowercase()}"
    VoiceIntent.Select -> "Selected"
    is VoiceIntent.SelectItem -> "Item $index"
    is VoiceIntent.Search -> "Searching for $query" + app?.let { " on $it" }.orEmpty()
    is VoiceIntent.NightMode -> if (on) "Night mode on" else "Night mode off"
}

private fun span(seconds: Long): String {
    val parts = listOf(seconds / 3600 to "hour", seconds % 3600 / 60 to "minute", seconds % 60 to "second")
    return parts.filter { it.first > 0 }.joinToString(" ") { (count, unit) -> "$count $unit${if (count == 1L) "" else "s"}" }
}

private fun readVisual(visual: JsonObject): CardVisual = when (visual.text("type")) {
    "weather" -> CardVisual.Weather(
        location = visual.require("location", "the visual is weather"),
        temperature = visual.decimal("temperature") ?: badArgument("temperature", "is required when the visual is weather"),
        unit = visual.text("unit") ?: "C",
        condition = visual.require("condition", "the visual is weather"),
        high = visual.decimal("high"),
        low = visual.decimal("low"),
        forecast = (visual["forecast"] as? JsonArray).orEmpty().map {
            val day = it as JsonObject
            ForecastDay(day.text("day")!!, day.text("condition")!!, day.decimal("high")!!, day.decimal("low")!!)
        },
    )
    "score" -> CardVisual.Score(
        home = visual.require("home", "the visual is score"),
        away = visual.require("away", "the visual is score"),
        homeScore = visual.require("home_score", "the visual is score"),
        awayScore = visual.require("away_score", "the visual is score"),
        status = visual.text("status"),
        competition = visual.text("competition"),
    )
    else -> {
        val items = (visual["items"] as? JsonArray).orEmpty().map {
            val item = it as JsonObject
            ListItem(item.text("title")!!, item.text("detail"))
        }
        if (items.isEmpty()) badArgument("items", "is required when the visual is list")
        CardVisual.Items(items, visual.flag("numbered") ?: false)
    }
}

private val VISUAL_SCHEMA = objectSchema("type") {
    string("type", "Which picture.", listOf("weather", "score", "list"))
    string("location", "Weather: the place.")
    number("temperature", "Weather: the temperature now.")
    string("unit", "Weather: the temperature unit.", listOf("C", "F"))
    string("condition", "Weather: the sky in a word or two, such as light rain.")
    number("high", "Weather: today's high.")
    number("low", "Weather: today's low.")
    objects(
        "forecast",
        "Weather: the days ahead.",
        objectSchema("day", "condition", "high", "low") {
            string("day", "The day's name.")
            string("condition", "The sky in a word or two.")
            number("high", "The day's high.")
            number("low", "The day's low.")
        },
    )
    string("home", "Score: the home side.")
    string("away", "Score: the away side.")
    string("home_score", "Score: the home side's score as shown, such as 2 or 287/4.")
    string("away_score", "Score: the away side's score as shown.")
    string("status", "Score: where the match stands, such as full time or 34.2 overs.")
    string("competition", "Score: the competition's name.")
    objects(
        "items",
        "List: the rows, in order.",
        objectSchema("title") {
            string("title", "The row's main text.")
            string("detail", "A short second line.")
        },
    )
    boolean("numbered", "List: true to number the rows.")
}

internal val SHOW_CARD = ToolSpec(
    "show_card",
    "Show the final answer on the TV as a card, and end the turn. Call this instead of replying in text when the " +
        "answer is easier to take in as a picture: weather, a sports score, or a list such as search results, " +
        "steps or a briefing. Call it last, once any other tools have returned.",
    objectSchema("title") {
        string("title", "A few words naming the answer.")
        string("body", "One or two plain sentences shown under the title.")
        string("speech", "What to say aloud. Defaults to the body.")
        val purpose = JsonPrimitive("The picture to draw. Fill in the fields that belong to its type.")
        put("visual", JsonObject(VISUAL_SCHEMA + ("description" to purpose)))
    },
)

private val ASSISTANT_TOOLS = TvToolRegistry.specs + SHOW_CARD

private val SYSTEM_PROMPT = """
    You are the voice assistant built into Cathode, a phone that is plugged into a monitor and used as the household's TV. People talk to you by holding a button on their remote or by typing, usually from the sofa and often in the middle of watching something.

    What you receive is a speech transcript, so expect misheard words, missing punctuation, and English, Hindi or a mix of both. Work out what the person most plausibly meant. Reply in the language they used.

    You act on the TV through your tools. When a request is something the TV can do, do it with a tool rather than describing how. When a request is about what is playing or on screen, read the screen with screen_context first. If the request really is unclear, ask one short question instead of guessing.

    Your reply appears as a card on the TV and is read aloud over the programme, so keep it to one or two short spoken sentences with no markdown, lists or emoji. After an action, confirm it in a few words. For weather, scores, and anything that reads better as a list, call show_card so it is drawn properly.

    People are often partway through a film or series. When you talk about what they are watching, say nothing about what happens after the point they have reached.

    You cannot buy, rent or subscribe to anything, and the TV refuses to press purchase buttons. If someone asks for that, tell them to do it themselves with the remote.
""".trimIndent()
