package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The channel guide for remotes. Stream addresses never leave the TV, because a subscription playlist
 * often carries the account's password inside them.
 */
class LiveFeature(private val guide: ChannelGuide) : Feature {
    override val name = "live"

    override val events: Flow<FeatureEvent> get() = guide.state.map { FeatureEvent(summary(it)) }

    override fun permission(action: String): Permission? = PERMISSIONS[action]

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        "import" -> {
            val parsed = guide.importPlaylist(args.rawText("text", MAX_PLAYLIST_CHARS))
            if (parsed.entries.isEmpty()) bad("No channels were found in that playlist")
            summary(guide.state.value) {
                put("imported", parsed.entries.size)
                put("skipped", parsed.skipped)
            }
        }
        "channels" -> lineup(guide.state.value) { it.channels }
        "favourites" -> lineup(guide.state.value) { it.favouriteChannels }
        "tune" -> {
            val number = args.number("number", CHANNEL_NUMBERS)
            tuned(guide.tune(number), "There is no channel $number")
        }
        "up" -> tuned(guide.up(), "There are no channels yet")
        "down" -> tuned(guide.down(), "There are no channels yet")
        "last" -> tuned(guide.last(), "There is no earlier channel to go back to")
        "favourite" -> {
            val number = args.number("number", CHANNEL_NUMBERS)
            val channel = guide.setFavourite(number, args.flag("on")) ?: refuse(ErrorCode.NOT_FOUND, "There is no channel $number")
            wire(channel, guide.state.value)
        }
        "mapYouTube" -> {
            val channel = guide.mapYouTube(
                number = args.number("number", CHANNEL_NUMBERS),
                name = args.text("name", MAX_NAME),
                link = args.text("url", MAX_URL),
            ) ?: bad("That is not a YouTube link")
            wire(channel, guide.state.value)
        }
        "unmapYouTube" -> {
            val number = args.number("number", CHANNEL_NUMBERS)
            if (!guide.unmapYouTube(number)) refuse(ErrorCode.NOT_FOUND, "Channel $number is not a YouTube stream")
            summary(guide.state.value)
        }
        else -> refuse(ErrorCode.NOT_FOUND, "Live TV has no $action")
    }

    private fun tuned(result: TuneResult, missing: String): JsonObject = when (result) {
        is TuneResult.Tuned -> wire(result.channel, guide.state.value)
        TuneResult.NoSuchChannel -> refuse(ErrorCode.NOT_FOUND, missing)
        TuneResult.TunerFailed -> refuse(ErrorCode.UNAVAILABLE, "That channel could not be started")
    }

    private fun lineup(state: GuideState, pick: (GuideState) -> List<Channel>): JsonObject = summary(state) {
        put("list", buildJsonArray { pick(state).forEach { add(wire(it, state)) } })
    }

    private fun summary(state: GuideState, extra: JsonObjectBuilder.() -> Unit = {}): JsonObject = event("live.state") {
        put("channels", state.channels.size)
        state.currentChannel?.let { put("current", wire(it, state)) }
        state.previousChannel?.let { put("previous", wire(it, state)) }
        extra()
    }

    private fun wire(channel: Channel, state: GuideState): JsonObject = buildJsonObject {
        put("number", channel.number)
        put("name", channel.name)
        put("source", channel.source.name.lowercase())
        channel.logo?.let { put("logo", it) }
        channel.group?.let { put("group", it) }
        put("favourite", channel.url in state.favourites)
    }

    private companion object {
        const val MAX_PLAYLIST_CHARS = 4_000_000
        const val MAX_NAME = 80
        const val MAX_URL = 2048
        val PERMISSIONS = mapOf(
            "import" to Permission.MANAGE,
            "favourite" to Permission.MANAGE,
            "mapYouTube" to Permission.MANAGE,
            "unmapYouTube" to Permission.MANAGE,
            "tune" to Permission.NAVIGATE,
            "up" to Permission.NAVIGATE,
            "down" to Permission.NAVIGATE,
            "last" to Permission.NAVIGATE,
            "channels" to Permission.READ,
            "favourites" to Permission.READ,
        )
    }
}
