package io.github.imrkhn03.cathode.social

data class QuizQuestion(val text: String, val choices: List<String>, val answer: Int) {
    val usable: Boolean
        get() = text.isNotBlank() &&
            choices.size in 2..MAX_CHOICES &&
            choices.all { it.isNotBlank() } &&
            choices.distinct().size == choices.size &&
            answer in choices.indices

    companion object {
        const val MAX_CHOICES = 6
    }
}

data class RoundRequest(val topic: String?, val round: Int, val count: Int)

fun interface QuestionSource {
    suspend fun round(request: RoundRequest): List<QuizQuestion>
}

data class QuizRules(
    val rounds: Int = 3,
    val questionsPerRound: Int = 5,
    val timeLimitMs: Long = 20_000,
    val points: Int = 10,
)

data class QuizPlayer(val name: String, val score: Int = 0)

data class Standing(val rank: Int, val deviceId: String, val name: String, val score: Int)

sealed interface QuizPhase {
    data object Lobby : QuizPhase

    /** A question is on screen and its clock is running. */
    sealed interface Live : QuizPhase {
        val deadlineMs: Long
        val lockedOut: Set<String>
    }

    data class Open(override val deadlineMs: Long, override val lockedOut: Set<String> = emptySet()) : Live

    data class Answering(override val deadlineMs: Long, override val lockedOut: Set<String>, val by: String) : Live

    /** [answeredBy] is null when time ran out, everyone got it wrong, or the host moved on. */
    data class Revealed(val answeredBy: String?) : QuizPhase

    data object Finished : QuizPhase
}

enum class BuzzResult { FIRST, TOO_LATE, LOCKED_OUT, CLOSED, NOT_PLAYING }

enum class AnswerResult { CORRECT, WRONG, NOT_YOUR_TURN }

/**
 * Buzzers are judged by the order calls reach this state, and the clock is whatever the caller passes
 * in, so a phone with a wrong clock or a slow network gains nothing.
 */
data class Quiz(
    val rules: QuizRules,
    val topic: String? = null,
    val players: Map<String, QuizPlayer> = emptyMap(),
    val present: Set<String> = emptySet(),
    val round: Int = 0,
    val questions: List<QuizQuestion> = emptyList(),
    val index: Int = -1,
    val phase: QuizPhase = QuizPhase.Lobby,
) {
    val question: QuizQuestion? get() = questions.getOrNull(index)

    val finished: Boolean get() = phase == QuizPhase.Finished

    /** True when the next question has to come from a new round. */
    val awaitingRound: Boolean
        get() = (phase == QuizPhase.Lobby || phase is QuizPhase.Revealed) && index + 1 >= questions.size && round < rules.rounds

    fun join(deviceId: String, name: String): Quiz =
        copy(players = if (deviceId in players) players else players + (deviceId to QuizPlayer(name)), present = present + deviceId)

    fun leave(deviceId: String): Quiz {
        val left = copy(present = present - deviceId)
        return when (val live = phase) {
            is QuizPhase.Answering ->
                if (live.by == deviceId) left.copy(phase = QuizPhase.Open(live.deadlineMs, live.lockedOut)).closedIfNobodyCanBuzz() else left
            is QuizPhase.Open -> left.closedIfNobodyCanBuzz()
            else -> left
        }
    }

    fun beginRound(next: List<QuizQuestion>): Quiz = copy(round = round + 1, questions = next, index = -1)

    fun next(nowMs: Long): Quiz = when (phase) {
        QuizPhase.Lobby, is QuizPhase.Revealed -> when {
            index + 1 < questions.size -> copy(index = index + 1, phase = QuizPhase.Open(nowMs + rules.timeLimitMs))
            else -> copy(phase = QuizPhase.Finished)
        }
        is QuizPhase.Live -> copy(phase = QuizPhase.Revealed(null))
        QuizPhase.Finished -> this
    }

    fun expire(nowMs: Long): Quiz {
        val live = phase as? QuizPhase.Live ?: return this
        return if (nowMs >= live.deadlineMs) copy(phase = QuizPhase.Revealed(null)) else this
    }

    fun buzz(deviceId: String, nowMs: Long): Pair<Quiz, BuzzResult> {
        val now = expire(nowMs)
        val live = now.phase as? QuizPhase.Live ?: return now to BuzzResult.CLOSED
        return when {
            deviceId !in now.present -> now to BuzzResult.NOT_PLAYING
            deviceId in live.lockedOut -> now to BuzzResult.LOCKED_OUT
            live is QuizPhase.Answering -> now to if (live.by == deviceId) BuzzResult.FIRST else BuzzResult.TOO_LATE
            else -> now.copy(phase = QuizPhase.Answering(live.deadlineMs, live.lockedOut, deviceId)) to BuzzResult.FIRST
        }
    }

    fun answer(deviceId: String, choice: Int, nowMs: Long): Pair<Quiz, AnswerResult> {
        val now = expire(nowMs)
        val turn = now.phase as? QuizPhase.Answering
        val asked = now.question
        if (turn == null || turn.by != deviceId || asked == null) return now to AnswerResult.NOT_YOUR_TURN
        if (choice != asked.answer) {
            val reopened = now.copy(phase = QuizPhase.Open(turn.deadlineMs, turn.lockedOut + deviceId))
            return reopened.closedIfNobodyCanBuzz() to AnswerResult.WRONG
        }
        val player = now.players.getValue(deviceId)
        val scored = now.players + (deviceId to player.copy(score = player.score + rules.points))
        return now.copy(players = scored, phase = QuizPhase.Revealed(deviceId)) to AnswerResult.CORRECT
    }

    /** Equal scores share a rank and the next rank is skipped, so two winners are both first and the next is third. */
    fun standings(): List<Standing> {
        val ordered = players.entries.sortedByDescending { it.value.score }
        return ordered.map { (deviceId, player) ->
            Standing(1 + ordered.count { it.value.score > player.score }, deviceId, player.name, player.score)
        }
    }

    private fun closedIfNobodyCanBuzz(): Quiz {
        val open = phase as? QuizPhase.Open ?: return this
        return if (present.all { it in open.lockedOut }) copy(phase = QuizPhase.Revealed(null)) else this
    }
}
