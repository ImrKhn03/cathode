package io.github.imrkhn03.cathode.remote.client

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Base64

/*
 * What the TV's features answer and announce, read into plain values for the remote's screens. A reader
 * returns null for anything that is not the shape it knows, so a newer TV never crashes an older remote.
 */

private fun JsonElement?.obj(): JsonObject? = this as? JsonObject

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

private fun JsonObject.float(key: String): Float? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.floatOrNull

private fun JsonObject.items(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().mapNotNull { it.obj() }

private fun JsonObject.words(key: String): List<String> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { word -> word.isString }?.content }

private fun bytes(base64: String?): ByteArray? = try {
    base64?.let { Base64.getDecoder().decode(it) }
} catch (_: IllegalArgumentException) {
    null
}

/** What the assistant showed in answer to a request. */
data class VoiceAnswer(val title: String, val body: String, val error: Boolean)

/** Null when the request was interrupted by a newer one. */
fun voiceAnswer(reply: JsonElement): VoiceAnswer? {
    val card = reply.obj()?.get("card").obj() ?: return null
    return VoiceAnswer(card.text("title") ?: return null, card.text("body").orEmpty(), card.flag("error") ?: false)
}

sealed interface VoiceStep {
    data class Heard(val text: String, val final: Boolean) : VoiceStep
    data object Thinking : VoiceStep
    data class Working(val on: String) : VoiceStep
    data class Done(val answer: VoiceAnswer) : VoiceStep
    data object Cancelled : VoiceStep
}

/** One step of a request as the TV works through it, from the voice feature's events. */
fun voiceStep(event: JsonElement): VoiceStep? {
    val body = event.obj() ?: return null
    return when (body.text("type")) {
        "heard" -> VoiceStep.Heard(body.text("text").orEmpty(), body.flag("final") ?: false)
        "thinking" -> VoiceStep.Thinking
        "tool" -> VoiceStep.Working(body.text("tool").orEmpty())
        "agent_started" -> VoiceStep.Working(body.text("goal").orEmpty())
        "agent_step" -> VoiceStep.Working(body.text("action").orEmpty())
        "agent_finished" -> VoiceStep.Done(VoiceAnswer(if (body.flag("success") == true) "Done" else "Could not finish", body.text("summary").orEmpty(), body.flag("success") != true))
        "done" -> voiceAnswer(body["reply"] ?: return null)?.let(VoiceStep::Done)
        "cancelled", "agent_cancelled" -> VoiceStep.Cancelled
        else -> null
    }
}

/** The yes-or-no question the assistant is waiting on, from an assistant event or its `question` answer. */
fun assistantQuestion(data: JsonElement): String? = data.obj()?.text("question")

/** What the TV phone's own assistant is called, from its `status` answer; null while the TV cannot show it. */
fun phoneAssistantName(reply: JsonElement): String? = reply.obj()?.text("name")

/** The sound format of a stream the TV sends or expects: Opus at [rate] with [channels]. */
data class SoundFormat(val rate: Int, val channels: Int, val setup: ByteArray?)

fun soundFormat(reply: JsonElement): SoundFormat? {
    val body = reply.obj() ?: return null
    if (body.text("codec") != "opus") return null
    return SoundFormat(body.int("rate") ?: return null, body.int("channels") ?: return null, bytes(body.text("setup")))
}

sealed interface ListenEvent {
    class Sound(val seq: Long, val packet: ByteArray, val setup: ByteArray?) : ListenEvent
    data object PrivateStopped : ListenEvent
    data object KaraokeStopped : ListenEvent
}

fun listenEvent(event: JsonElement): ListenEvent? {
    val body = event.obj() ?: return null
    return when (body.text("t")) {
        "audio" -> ListenEvent.Sound(body.long("seq") ?: return null, bytes(body.text("data")) ?: return null, bytes(body.text("setup")))
        "stopped" -> ListenEvent.PrivateStopped
        "karaoke.stopped" -> ListenEvent.KaraokeStopped
        else -> null
    }
}

data class ListenStatus(
    val privateFor: Set<String>,
    val captions: Boolean,
    val captionsProblem: String?,
    val karaoke: Boolean,
)

fun listenStatus(reply: JsonElement): ListenStatus? {
    val body = reply.obj() ?: return null
    return ListenStatus(
        privateFor = body.words("private").toSet(),
        captions = body.flag("captions") ?: return null,
        captionsProblem = body.text("captionsProblem"),
        karaoke = body.flag("karaoke") ?: false,
    )
}

data class PutIoEntry(val id: Long, val title: String, val folder: Boolean, val playable: Boolean, val size: Long)

data class PutIoListing(val folder: PutIoEntry?, val parent: Long?, val entries: List<PutIoEntry>, val more: Boolean)

/** [state] is linked, unlinked, rejected or waiting; [code] is what to type at put.io/link while waiting. */
data class PutIoAccount(val state: String, val username: String?, val code: String?)

fun putIoAccount(reply: JsonElement): PutIoAccount? {
    val body = reply.obj() ?: return null
    return PutIoAccount(body.text("state") ?: return null, body.text("username"), body.text("code"))
}

fun putIoListing(reply: JsonElement): PutIoListing? {
    val body = reply.obj() ?: return null
    if (body.text("type") != "putio.files") return null
    val folder = body["folder"].obj()
    return PutIoListing(
        folder = folder?.let(::putIoEntry),
        parent = folder?.long("parent"),
        entries = body.items("files").mapNotNull(::putIoEntry),
        more = body.flag("more") ?: false,
    )
}

private fun putIoEntry(file: JsonObject): PutIoEntry? {
    val kind = file.text("kind") ?: return null
    return PutIoEntry(
        id = file.long("id") ?: return null,
        title = file.text("title") ?: file.text("name") ?: return null,
        folder = kind == "folder",
        playable = kind == "video" || kind == "audio",
        size = file.long("size") ?: 0,
    )
}

data class TvChannel(val number: Int, val name: String, val group: String?, val favourite: Boolean)

data class LiveLineup(val current: TvChannel?, val channels: List<TvChannel>)

fun liveLineup(reply: JsonElement): LiveLineup? {
    val body = reply.obj() ?: return null
    if (body.text("type") != "live.state") return null
    return LiveLineup(body["current"].obj()?.let(::tvChannel), body.items("list").mapNotNull(::tvChannel))
}

fun tvChannel(reply: JsonElement): TvChannel? {
    val body = reply.obj() ?: return null
    return TvChannel(body.int("number") ?: return null, body.text("name") ?: return null, body.text("group"), body.flag("favourite") ?: false)
}

data class PartyPerson(val id: String, val name: String)

data class PickCard(val id: String, val title: String, val art: String?)

/** A group pick: everyone swipes through the same titles and the first one all like wins. */
data class PickState(
    val open: Boolean,
    val deck: List<PickCard>?,
    val waitingOn: List<String>,
    val outcome: String?,
    val winner: PickCard?,
)

data class QueueItem(val id: Int, val title: String, val by: String, val byName: String)

data class QueueState(val current: QueueItem?, val upcoming: List<QueueItem>, val skipVotes: Int, val skipVotesNeeded: Int)

data class QuizStanding(val rank: Int, val id: String, val name: String, val score: Int)

/** [phase] is none, lobby, open, answering, revealed or finished. */
data class QuizState(
    val phase: String,
    val topic: String?,
    val number: Int,
    val of: Int,
    val question: String?,
    val choices: List<String>,
    val remainingMs: Long?,
    val lockedOut: Set<String>,
    val answering: PartyPerson?,
    val answer: Int?,
    val standings: List<QuizStanding>,
)

sealed interface PartyUpdate {
    data class Pick(val state: PickState) : PartyUpdate
    data class Queue(val state: QueueState) : PartyUpdate
    data class Quiz(val state: QuizState) : PartyUpdate

    /** The titles this phone still has to vote on, sent to it alone. */
    data class Deck(val cards: List<PickCard>) : PartyUpdate
    data object BuzzedFirst : PartyUpdate
}

/** A party answer or event. A pick's [PickState.deck] is null in events meant for everyone: keep the last one dealt. */
fun partyUpdate(data: JsonElement): PartyUpdate? {
    val body = data.obj() ?: return null
    return when (body.text("type")) {
        "pick.state" -> PartyUpdate.Pick(
            PickState(
                open = body.flag("open") ?: false,
                deck = (body["deck"] as? JsonArray)?.mapNotNull { it.obj()?.let(::pickCard) },
                waitingOn = body.items("members").filter { (it.int("left") ?: 0) > 0 }.mapNotNull { it.text("name") },
                outcome = body.text("outcome"),
                winner = body["winner"].obj()?.let(::pickCard),
            ),
        )
        "queue.state" -> PartyUpdate.Queue(
            QueueState(
                current = body["current"].obj()?.let(::queueItem),
                upcoming = body.items("upcoming").mapNotNull(::queueItem),
                skipVotes = body.int("skipVotes") ?: 0,
                skipVotesNeeded = body.int("skipVotesNeeded") ?: 0,
            ),
        )
        "quiz.state" -> PartyUpdate.Quiz(
            QuizState(
                phase = body.text("phase") ?: return null,
                topic = body.text("topic"),
                number = body.int("number") ?: 0,
                of = body.int("of") ?: 0,
                question = body.text("question"),
                choices = body.words("choices"),
                remainingMs = body.long("remainingMs"),
                lockedOut = body.words("lockedOut").toSet(),
                answering = body["answering"].obj()?.let(::person),
                answer = body.int("answer"),
                standings = body.items("standings").mapNotNull { row ->
                    QuizStanding(row.int("rank") ?: return@mapNotNull null, row.text("id").orEmpty(), row.text("name").orEmpty(), row.int("score") ?: 0)
                },
            ),
        )
        "pick.deck" -> PartyUpdate.Deck(body.items("deck").mapNotNull(::pickCard))
        "quiz.buzz" -> if (body.flag("first") == true) PartyUpdate.BuzzedFirst else null
        else -> null
    }
}

private fun person(body: JsonObject): PartyPerson? = PartyPerson(body.text("id") ?: return null, body.text("name").orEmpty())

private fun pickCard(body: JsonObject): PickCard? = PickCard(body.text("id") ?: return null, body.text("title") ?: return null, body.text("art"))

private fun queueItem(body: JsonObject): QueueItem? =
    QueueItem(body.int("id") ?: return null, body.text("title").orEmpty(), body.text("by").orEmpty(), body.text("byName").orEmpty())

/** A note the TV is showing. [action] names what its button does, when it has one. */
data class TvToast(val id: String, val title: String, val body: String?, val action: String?)

sealed interface ToastUpdate {
    data class Showing(val toast: TvToast) : ToastUpdate
    data object Cleared : ToastUpdate
}

/** From a ticker event; null when the event is about something other than the toast on screen. */
fun toastUpdate(event: JsonElement): ToastUpdate? {
    val body = event.obj() ?: return null
    if (body.text("type") != "toast") return null
    val toast = body["toast"].obj() ?: return ToastUpdate.Cleared
    return ToastUpdate.Showing(
        TvToast(
            id = toast.text("id") ?: return null,
            title = toast.text("title") ?: return null,
            body = toast.text("body"),
            action = toast["action"].obj()?.text("label"),
        ),
    )
}

data class ScreenCredit(val name: String, val role: String)

/** What the second screen knows about whatever is playing. */
data class AboutPlaying(
    val title: String,
    val episode: String?,
    val cast: List<ScreenCredit>,
    val trivia: List<String>,
    val lyrics: List<String>,
    val lyricNow: Int,
    val score: List<String>,
)

fun aboutPlaying(reply: JsonElement): AboutPlaying? {
    val body = reply.obj() ?: return null
    val watching = body["watching"].obj() ?: return null
    val season = watching.int("season")
    val episode = watching.int("episode")
    val lyrics = body["lyrics"].obj()
    val card = body["scorecard"].obj()
    return AboutPlaying(
        title = watching.text("title") ?: return null,
        episode = listOfNotNull(
            if (season != null && episode != null) "Season $season, episode $episode" else null,
            watching.text("episodeTitle"),
            watching.text("artist"),
        ).joinToString(" · ").ifEmpty { null },
        cast = body["credits"].obj()?.items("cast").orEmpty().mapNotNull { ScreenCredit(it.text("name") ?: return@mapNotNull null, it.text("role").orEmpty()) },
        trivia = body.words("trivia"),
        lyrics = lyrics?.items("lines").orEmpty().mapNotNull { it.text("text") },
        lyricNow = lyrics?.int("current") ?: -1,
        score = listOfNotNull(card?.text("status")) + card?.items("lines").orEmpty().map { line ->
            listOfNotNull(line.text("side"), line.text("score"), line.text("detail")).joinToString("  ")
        },
    )
}

private const val DEFAULT_PAUSE_MINUTES = 4

data class CameraState(
    val sensors: Boolean,
    val gestures: Boolean,
    val pointing: Boolean,
    val awayPause: Boolean,
    val pauseAfterEmptyMinutes: Int,
    val doze: Boolean,
    val running: Boolean,
    val people: Int,
    val problem: String?,
)

fun cameraState(reply: JsonElement): CameraState? {
    val body = reply.obj() ?: return null
    val settings = body["settings"].obj() ?: return null
    return CameraState(
        sensors = body.flag("sensors") ?: return null,
        gestures = settings.flag("gestures") ?: false,
        pointing = settings.flag("pointing") ?: false,
        awayPause = body.flag("awayPause") ?: settings.flag("presence") ?: false,
        pauseAfterEmptyMinutes = settings["rules"].obj()?.int("pauseAfterEmptyMinutes") ?: DEFAULT_PAUSE_MINUTES,
        doze = settings.flag("doze") ?: false,
        running = body.flag("running") ?: false,
        people = body.int("people") ?: 0,
        problem = body.text("problem"),
    )
}

data class WakeWord(val enabled: Boolean, val micOpen: Boolean, val problem: String?)

fun wakeWord(reply: JsonElement): WakeWord? {
    val body = reply.obj() ?: return null
    return WakeWord(body.flag("enabled") ?: return null, body.flag("micOpen") ?: false, body.text("problem"))
}

/** The loudness of a PCM level reading the TV reports, as a share of full scale for a meter. */
fun levelShare(reply: JsonElement, floorDb: Float = -60f): Float {
    val db = reply.obj()?.float("level") ?: return 0f
    return ((db - floorDb) / -floorDb).coerceIn(0f, 1f)
}

data class RoutineEntry(val name: String, val enabled: Boolean, val nextRunMs: Long?)

fun routineEntries(reply: JsonElement): List<RoutineEntry> {
    val body = reply.obj() ?: return emptyList()
    val next = body["nextRuns"].obj()
    return body.items("routines").mapNotNull { routine ->
        val name = routine.text("name") ?: return@mapNotNull null
        RoutineEntry(name, routine.flag("enabled") ?: true, next?.long(name))
    }
}

/** How long until the sleep timer puts the TV in standby, or null when none is running. */
fun sleepRemainingMs(reply: JsonElement): Long? = reply.obj()?.long("remainingMs")

/** A virtual gamepad as the TV reads it: sticks run from -1 to 1 with up negative, triggers from 0 to 1. */
data class PadState(
    val buttons: Set<String> = emptySet(),
    val leftX: Float = 0f,
    val leftY: Float = 0f,
    val rightX: Float = 0f,
    val rightY: Float = 0f,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f,
) {
    fun toJson(): JsonObject = JsonObject(
        mapOf(
            "buttons" to JsonArray(buttons.sorted().map(::JsonPrimitive)),
            "leftX" to JsonPrimitive(leftX),
            "leftY" to JsonPrimitive(leftY),
            "rightX" to JsonPrimitive(rightX),
            "rightY" to JsonPrimitive(rightY),
            "leftTrigger" to JsonPrimitive(leftTrigger),
            "rightTrigger" to JsonPrimitive(rightTrigger),
        ),
    )
}

/**
 * Where a thumb at ([dx], [dy]) from a stick's centre puts it, each axis from -1 to 1. A touch inside
 * [deadZone] of the radius is the centre, and beyond the rim it stays on the rim.
 */
fun stickPosition(dx: Float, dy: Float, radius: Float, deadZone: Float = 0.12f): Pair<Float, Float> {
    if (radius <= 0f) return 0f to 0f
    val length = kotlin.math.hypot(dx, dy)
    if (length <= radius * deadZone) return 0f to 0f
    val reach = minOf(length, radius)
    val scale = (reach - radius * deadZone) / (radius - radius * deadZone) / length
    return dx * scale to dy * scale
}

/** What the TV does with what phones tell it. Each is off until the TV's owner turns it on. */
data class TvPhoneSettings(val calls: Boolean, val notificationApps: Set<String>, val calendarNudges: Boolean, val presence: Boolean)

fun tvPhoneSettings(reply: JsonElement): TvPhoneSettings? {
    val body = reply.obj() ?: return null
    return TvPhoneSettings(
        calls = body.flag("calls") ?: false,
        notificationApps = body.words("notificationApps").toSet(),
        calendarNudges = body.flag("calendarNudges") ?: false,
        presence = body.flag("presence") ?: false,
    )
}
