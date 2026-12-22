package io.github.imrkhn03.cathode.smarthome

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A password or token. It prints as dots so it cannot reach a log through string formatting. */
@Serializable
@JvmInline
value class Secret(val value: String) {
    override fun toString(): String = "••••"
}

/** A Home Assistant entity such as `scene.movie_night`. */
@Serializable
@JvmInline
value class EntityId(val value: String) {
    init {
        require(PATTERN.matches(value)) { "Not a Home Assistant entity id" }
    }

    val domain: String get() = value.substringBefore('.')

    override fun toString(): String = value

    companion object {
        private val PATTERN = Regex("[a-z0-9_]+\\.[a-z0-9_]+")

        fun parse(raw: String): EntityId? = raw.trim().takeIf(PATTERN::matches)?.let(::EntityId)
    }
}

/** The discriminator matches the wire format, so commands inside settings read the same as on the link. */
internal val StrictJson = Json {
    classDiscriminator = "t"
    encodeDefaults = true
}

internal val LenientJson = Json {
    classDiscriminator = "t"
    encodeDefaults = true
    ignoreUnknownKeys = true
}
