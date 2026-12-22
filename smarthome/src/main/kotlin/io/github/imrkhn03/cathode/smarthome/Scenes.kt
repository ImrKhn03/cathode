package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.NowPlaying
import kotlinx.serialization.Serializable

enum class MediaPhase { STOPPED, PAUSED, PLAYING }

enum class MediaEvent { PLAY, PAUSE, STOP }

fun phaseOf(nowPlaying: NowPlaying?): MediaPhase = when {
    nowPlaying == null -> MediaPhase.STOPPED
    nowPlaying.playing -> MediaPhase.PLAYING
    else -> MediaPhase.PAUSED
}

/** Pausing only counts from playing, so opening an app that starts out paused leaves the lights alone. */
fun mediaEvent(previous: MediaPhase, current: MediaPhase): MediaEvent? = when {
    previous == current -> null
    current == MediaPhase.PLAYING -> MediaEvent.PLAY
    current == MediaPhase.STOPPED -> MediaEvent.STOP
    previous == MediaPhase.PLAYING -> MediaEvent.PAUSE
    else -> null
}

/** The lighting scene the user chose for each media event. Null leaves the lights alone. */
@Serializable
data class SceneMapping(
    val onPlay: EntityId? = null,
    val onPause: EntityId? = null,
    val onStop: EntityId? = null,
) {
    fun sceneFor(event: MediaEvent): EntityId? = when (event) {
        MediaEvent.PLAY -> onPlay
        MediaEvent.PAUSE -> onPause
        MediaEvent.STOP -> onStop
    }
}

/** "Movie night" in one phrase: a Home Assistant scene, then commands for the stick such as opening an app. */
@Serializable
data class NamedScene(
    val name: String,
    val scene: EntityId? = null,
    val commands: List<Command> = emptyList(),
)

fun List<NamedScene>.named(phrase: String): NamedScene? =
    firstOrNull { it.name.equals(phrase.trim(), ignoreCase = true) }
