package io.github.imrkhn03.cathode.stick.voice

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The assistant's yes-or-no questions before a step it should not take alone, such as signing out.
 * The TV shows the question and any remote can answer. No answer in time counts as no.
 */
class AgentQuestions(private val answerWithinMs: Long = 30_000) {
    private class Pending(val question: String, val answer: CompletableDeferred<Boolean>)

    private val state = MutableStateFlow<Pending?>(null)
    private val shown = MutableStateFlow<String?>(null)

    val question: StateFlow<String?> = shown.asStateFlow()

    suspend fun ask(question: String): Boolean {
        val pending = Pending(question, CompletableDeferred())
        state.value?.answer?.complete(false)
        state.value = pending
        shown.value = question
        return try {
            withTimeoutOrNull(answerWithinMs) { pending.answer.await() } ?: false
        } finally {
            if (state.compareAndSet(pending, null)) shown.value = null
        }
    }

    /** False when nothing was being asked. */
    fun answer(yes: Boolean): Boolean = state.value?.answer?.complete(yes) ?: false
}

internal class QuestionsFeature(private val questions: AgentQuestions) : Feature {
    override val name = "assistant"

    override val events: Flow<FeatureEvent> = questions.question.map { question ->
        FeatureEvent(buildJsonObject { put("question", question?.let(::JsonPrimitive) ?: JsonNull) })
    }

    override fun permission(action: String): Permission? = when (action) {
        "answer" -> Permission.TEXT
        "question" -> Permission.READ
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        "question" -> buildJsonObject { put("question", questions.question.value?.let(::JsonPrimitive) ?: JsonNull) }
        "answer" -> {
            val yes = (args["yes"] as? JsonPrimitive)?.booleanOrNull
                ?: throw FeatureException(ErrorCode.BAD_REQUEST, "Answer with yes set to true or false")
            buildJsonObject { put("answered", questions.answer(yes)) }
        }
        else -> throw FeatureException(ErrorCode.NOT_FOUND, "The assistant has no action named $action")
    }
}
