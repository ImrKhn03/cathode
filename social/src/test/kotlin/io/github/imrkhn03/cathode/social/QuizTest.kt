package io.github.imrkhn03.cathode.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuizTest {
    private val capital = QuizQuestion("Capital of France?", listOf("Paris", "Rome", "Oslo"), answer = 0)
    private val sum = QuizQuestion("Two plus two?", listOf("Three", "Four"), answer = 1)
    private val rules = QuizRules(rounds = 2, questionsPerRound = 2, timeLimitMs = 20_000, points = 10)
    private val opened = 1_000L
    private val deadline = opened + 20_000

    private fun asking(vararg players: String): Quiz =
        players.fold(Quiz(rules).beginRound(listOf(capital, sum))) { quiz, player -> quiz.join(player, player.uppercase()) }
            .next(opened)

    private fun Quiz.buzzed(player: String, at: Long = opened + 1): Quiz = buzz(player, at).first

    private fun Quiz.answered(player: String, choice: Int, at: Long = opened + 2): Quiz = answer(player, choice, at).first

    @Test
    fun `the first buzz to arrive wins the right to answer and later ones are too late`() {
        val (afterFirst, first) = asking("a", "b").buzz("b", opened + 500)
        val (afterSecond, second) = afterFirst.buzz("a", opened + 501)
        assertEquals(BuzzResult.FIRST, first)
        assertEquals(BuzzResult.TOO_LATE, second)
        assertEquals("b", (afterSecond.phase as QuizPhase.Answering).by)
    }

    @Test
    fun `a correct answer scores and closes the question`() {
        val (quiz, result) = asking("a", "b").buzzed("a").answer("a", 0, opened + 2)
        assertEquals(AnswerResult.CORRECT, result)
        assertEquals(QuizPhase.Revealed(answeredBy = "a"), quiz.phase)
        assertEquals(10, quiz.players.getValue("a").score)
        assertEquals(0, quiz.players.getValue("b").score)
    }

    @Test
    fun `a wrong answer locks that player out and reopens the buzzers for the others`() {
        val (quiz, result) = asking("a", "b").buzzed("a").answer("a", 2, opened + 2)
        assertEquals(AnswerResult.WRONG, result)
        assertEquals(QuizPhase.Open(deadline, lockedOut = setOf("a")), quiz.phase)
        assertEquals(0, quiz.players.getValue("a").score)
        assertEquals(BuzzResult.LOCKED_OUT, quiz.buzz("a", opened + 3).second)
        assertEquals(BuzzResult.FIRST, quiz.buzz("b", opened + 3).second)
    }

    @Test
    fun `a lockout lasts for one question only`() {
        val nextQuestion = asking("a", "b").buzzed("a").answered("a", 2).buzzed("b").answered("b", 0).next(30_000)
        assertEquals(sum, nextQuestion.question)
        assertEquals(BuzzResult.FIRST, nextQuestion.buzz("a", 30_001).second)
    }

    @Test
    fun `the question closes unanswered once everyone present is locked out`() {
        val quiz = asking("a", "b").buzzed("a").answered("a", 1).buzzed("b").answered("b", 2)
        assertEquals(QuizPhase.Revealed(answeredBy = null), quiz.phase)
        assertEquals(listOf(0, 0), quiz.players.values.map { it.score })
    }

    @Test
    fun `only the player who buzzed may answer`() {
        val (quiz, result) = asking("a", "b").buzzed("a").answer("b", 0, opened + 2)
        assertEquals(AnswerResult.NOT_YOUR_TURN, result)
        assertEquals("a", (quiz.phase as QuizPhase.Answering).by)
        assertEquals(AnswerResult.NOT_YOUR_TURN, asking("a").answer("a", 0, opened + 2).second)
    }

    @Test
    fun `a buzz one millisecond before the limit counts and one at the limit does not`() {
        assertEquals(BuzzResult.FIRST, asking("a").buzz("a", deadline - 1).second)
        val (late, result) = asking("a").buzz("a", deadline)
        assertEquals(BuzzResult.CLOSED, result)
        assertEquals(QuizPhase.Revealed(answeredBy = null), late.phase)
    }

    @Test
    fun `time running out while someone is answering closes the question without a score`() {
        val (quiz, result) = asking("a").buzzed("a").answer("a", 0, deadline)
        assertEquals(AnswerResult.NOT_YOUR_TURN, result)
        assertEquals(QuizPhase.Revealed(answeredBy = null), quiz.phase)
        assertEquals(0, quiz.players.getValue("a").score)
    }

    @Test
    fun `the clock is left alone before the limit`() {
        val quiz = asking("a")
        assertEquals(quiz, quiz.expire(deadline - 1))
    }

    @Test
    fun `someone who has not joined cannot buzz`() {
        val (quiz, result) = asking("a").buzz("stranger", opened + 1)
        assertEquals(BuzzResult.NOT_PLAYING, result)
        assertEquals(QuizPhase.Open(deadline), quiz.phase)
    }

    @Test
    fun `a player who joins during a question can buzz on it`() {
        assertEquals(BuzzResult.FIRST, asking("a").join("late", "Late").buzz("late", opened + 5).second)
    }

    @Test
    fun `the answering player leaving reopens the buzzers`() {
        val quiz = asking("a", "b").buzzed("a").leave("a")
        assertEquals(QuizPhase.Open(deadline), quiz.phase)
        assertEquals(BuzzResult.FIRST, quiz.buzz("b", opened + 3).second)
    }

    @Test
    fun `the last player able to buzz leaving closes the question`() {
        val quiz = asking("a", "b").buzzed("a").answered("a", 2).leave("b")
        assertEquals(QuizPhase.Revealed(answeredBy = null), quiz.phase)
    }

    @Test
    fun `the host moving on reveals the answer first, then opens the next question`() {
        val revealed = asking("a").next(opened + 5)
        assertEquals(QuizPhase.Revealed(answeredBy = null), revealed.phase)
        val following = revealed.next(50_000)
        assertEquals(sum, following.question)
        assertEquals(QuizPhase.Open(deadlineMs = 70_000), following.phase)
    }

    @Test
    fun `a new round is wanted when a round is used up, and the quiz finishes after the last one`() {
        val endOfRoundOne = asking("a").next(2_000).next(3_000).next(4_000)
        assertTrue(endOfRoundOne.awaitingRound)
        val roundTwo = endOfRoundOne.beginRound(listOf(sum)).next(5_000)
        assertEquals(2, roundTwo.round)
        assertEquals(sum, roundTwo.question)
        val ended = roundTwo.next(6_000)
        assertFalse(ended.awaitingRound)
        assertTrue(ended.next(7_000).finished)
    }

    @Test
    fun `equal scores share a rank, the next rank is skipped, and ties keep joining order`() {
        val quiz = Quiz(rules).copy(
            players = linkedMapOf(
                "a" to QuizPlayer("Asha", 10),
                "b" to QuizPlayer("Ben", 20),
                "c" to QuizPlayer("Cy", 20),
                "d" to QuizPlayer("Dee", 0),
            ),
        )
        assertEquals(
            listOf(
                Standing(1, "b", "Ben", 20),
                Standing(1, "c", "Cy", 20),
                Standing(3, "a", "Asha", 10),
                Standing(4, "d", "Dee", 0),
            ),
            quiz.standings(),
        )
    }

    @Test
    fun `a question with a bad answer key, one choice, a blank or a repeated choice is not usable`() {
        assertTrue(capital.usable)
        assertFalse(capital.copy(answer = 3).usable)
        assertFalse(capital.copy(answer = -1).usable)
        assertFalse(capital.copy(choices = listOf("Paris")).usable)
        assertFalse(capital.copy(text = " ").usable)
        assertFalse(capital.copy(choices = listOf("Paris", "", "Oslo")).usable)
        assertFalse(capital.copy(choices = listOf("Paris", "Paris", "Oslo")).usable)
    }
}
