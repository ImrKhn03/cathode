package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class QuizHost(
    private val questions: QuestionSource,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val tell: (data: JsonObject, to: String?) -> Unit,
) {
    private val mutex = Mutex()
    private var timer: Job? = null

    /** A finished quiz stays here with its standings until the next one starts. */
    val state = MutableStateFlow<Quiz?>(null)

    suspend fun call(caller: Caller, action: String, args: JsonObject): JsonObject = mutex.withLock {
        when (action) {
            "quiz.start" -> start(args)
            "quiz.join" -> publish(running().join(caller.deviceId, caller.name))
            "quiz.buzz" -> buzz(caller)
            "quiz.answer" -> answer(caller, args)
            "quiz.next" -> next()
            "quiz.end" -> {
                timer?.cancel()
                publish(running().copy(phase = QuizPhase.Finished))
            }
            "quiz.state" -> summary(state.value)
            "quiz.standings" -> buildJsonObject {
                put("final", state.value?.finished == true)
                put("standings", standings(state.value))
            }
            else -> refuse(ErrorCode.NOT_FOUND, "The party has no $action")
        }
    }

    suspend fun leave(deviceId: String) = mutex.withLock {
        state.value?.takeIf { !it.finished && deviceId in it.present }?.let { publish(it.leave(deviceId)) }
    }

    private suspend fun start(args: JsonObject): JsonObject {
        if (state.value?.finished == false) refuse(ErrorCode.UNAVAILABLE, "A quiz is already running")
        val rules = QuizRules(
            rounds = args.optionalNumber("rounds", 1..MAX_ROUNDS) ?: DEFAULT_RULES.rounds,
            questionsPerRound = args.optionalNumber("questions", 1..MAX_QUESTIONS) ?: DEFAULT_RULES.questionsPerRound,
            timeLimitMs = args.optionalNumber("seconds", MIN_SECONDS..MAX_SECONDS)?.let { it * 1000L } ?: DEFAULT_RULES.timeLimitMs,
        )
        val quiz = Quiz(rules, args.optionalText("topic", MAX_TOPIC))
        timer?.cancel()
        return publish(quiz.beginRound(roundOf(quiz)))
    }

    private suspend fun next(): JsonObject {
        val quiz = running()
        val ready = if (quiz.awaitingRound) quiz.beginRound(roundOf(quiz)) else quiz
        timer?.cancel()
        val advanced = ready.next(nowMs())
        (advanced.phase as? QuizPhase.Open)?.let { expireAt(it.deadlineMs) }
        return publish(advanced)
    }

    private fun buzz(caller: Caller): JsonObject {
        val (quiz, result) = running().buzz(caller.deviceId, nowMs())
        if (result == BuzzResult.NOT_PLAYING) bad("Join the quiz first")
        if (result == BuzzResult.FIRST) tell(event("quiz.buzz") { put("first", true) }, caller.deviceId)
        return publish(quiz) { put("result", result.name.lowercase()) }
    }

    private fun answer(caller: Caller, args: JsonObject): JsonObject {
        val choice = args.number("choice", 0 until QuizQuestion.MAX_CHOICES)
        val (quiz, result) = running().answer(caller.deviceId, choice, nowMs())
        if (result == AnswerResult.WRONG) tell(event("quiz.locked"), caller.deviceId)
        return publish(quiz) { put("result", result.name.lowercase()) }
    }

    private suspend fun roundOf(quiz: Quiz): List<QuizQuestion> {
        val count = quiz.rules.questionsPerRound
        return questions.round(RoundRequest(quiz.topic, quiz.round + 1, count)).filter { it.usable }.take(count)
            .ifEmpty { refuse(ErrorCode.UNAVAILABLE, "No questions could be written right now") }
    }

    private fun running(): Quiz = state.value?.takeUnless { it.finished } ?: refuse(ErrorCode.NOT_FOUND, "No quiz is running")

    /** The wait is measured against the injected clock again after every sleep, so the two cannot drift apart. */
    private fun expireAt(deadlineMs: Long) {
        timer = scope.launch {
            while (true) {
                val wait = deadlineMs - nowMs()
                if (wait <= 0) break
                delay(wait)
            }
            mutex.withLock { state.value?.let { publish(it.expire(nowMs())) } }
        }
    }

    private fun publish(quiz: Quiz, extra: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        val changed = quiz != state.value
        state.value = quiz
        if (changed) tell(summary(quiz), null)
        return summary(quiz, extra)
    }

    private fun summary(quiz: Quiz?, extra: JsonObjectBuilder.() -> Unit = {}): JsonObject = event("quiz.state") {
        if (quiz == null) {
            put("phase", "none")
            return@event
        }
        val phase = quiz.phase
        put(
            "phase",
            when (phase) {
                QuizPhase.Lobby -> "lobby"
                is QuizPhase.Open -> "open"
                is QuizPhase.Answering -> "answering"
                is QuizPhase.Revealed -> "revealed"
                QuizPhase.Finished -> "finished"
            },
        )
        quiz.topic?.let { put("topic", it) }
        put("round", quiz.round)
        put("rounds", quiz.rules.rounds)
        put("number", quiz.index + 1)
        put("of", quiz.questions.size)
        val asked = quiz.question
        if (asked != null && (phase is QuizPhase.Live || phase is QuizPhase.Revealed)) {
            put("question", asked.text)
            put("choices", JsonArray(asked.choices.map { JsonPrimitive(it) }))
        }
        if (phase is QuizPhase.Live) {
            put("remainingMs", (phase.deadlineMs - nowMs()).coerceAtLeast(0))
            put("lockedOut", JsonArray(phase.lockedOut.map { JsonPrimitive(it) }))
        }
        if (phase is QuizPhase.Answering) put("answering", person(quiz, phase.by))
        if (phase is QuizPhase.Revealed && asked != null) {
            put("answer", asked.answer)
            phase.answeredBy?.let { put("answeredBy", person(quiz, it)) }
        }
        put("standings", standings(quiz))
        extra()
    }

    private fun person(quiz: Quiz, deviceId: String): JsonObject = buildJsonObject {
        put("id", deviceId)
        put("name", quiz.players[deviceId]?.name.orEmpty())
    }

    private fun standings(quiz: Quiz?): JsonArray = buildJsonArray {
        quiz?.standings()?.forEach {
            add(
                buildJsonObject {
                    put("rank", it.rank)
                    put("id", it.deviceId)
                    put("name", it.name)
                    put("score", it.score)
                },
            )
        }
    }

    private companion object {
        val DEFAULT_RULES = QuizRules()
        const val MAX_ROUNDS = 10
        const val MAX_QUESTIONS = 20
        const val MIN_SECONDS = 5
        const val MAX_SECONDS = 120
        const val MAX_TOPIC = 100
    }
}
