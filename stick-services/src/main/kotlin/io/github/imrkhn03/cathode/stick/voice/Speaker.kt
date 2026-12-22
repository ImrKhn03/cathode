package io.github.imrkhn03.cathode.stick.voice

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Who asked for what the assistant is doing, so its tools are held to that remote's permissions. */
internal class Speaker(val caller: Caller) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<Speaker>
}

/** Runs [inner] with its caller in the coroutine context, where the TV's tools look for it. */
internal class SpokenBy(private val inner: Feature) : Feature by inner {
    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement =
        withContext(Speaker(caller)) { inner.call(caller, action, args) }
}
