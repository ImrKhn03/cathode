package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.protocol.Command
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScenesTest {
    @Test
    fun `starting or resuming playback is a play event`() {
        assertEquals(MediaEvent.PLAY, mediaEvent(MediaPhase.STOPPED, MediaPhase.PLAYING))
        assertEquals(MediaEvent.PLAY, mediaEvent(MediaPhase.PAUSED, MediaPhase.PLAYING))
    }

    @Test
    fun `pausing what was playing is a pause event`() {
        assertEquals(MediaEvent.PAUSE, mediaEvent(MediaPhase.PLAYING, MediaPhase.PAUSED))
    }

    @Test
    fun `playback ending is a stop event`() {
        assertEquals(MediaEvent.STOP, mediaEvent(MediaPhase.PLAYING, MediaPhase.STOPPED))
        assertEquals(MediaEvent.STOP, mediaEvent(MediaPhase.PAUSED, MediaPhase.STOPPED))
    }

    @Test
    fun `nothing changing or an app opening paused is no event`() {
        assertNull(mediaEvent(MediaPhase.PLAYING, MediaPhase.PLAYING))
        assertNull(mediaEvent(MediaPhase.STOPPED, MediaPhase.PAUSED))
    }

    @Test
    fun `the phase follows now playing`() {
        assertEquals(MediaPhase.STOPPED, phaseOf(null))
        assertEquals(MediaPhase.PLAYING, phaseOf(playing()))
        assertEquals(MediaPhase.PAUSED, phaseOf(playing(playing = false)))
    }

    @Test
    fun `each media event maps to the scene the user chose for it`() {
        val mapping = SceneMapping(onPlay = EntityId("scene.dim"), onPause = EntityId("scene.half"))
        assertEquals(EntityId("scene.dim"), mapping.sceneFor(MediaEvent.PLAY))
        assertEquals(EntityId("scene.half"), mapping.sceneFor(MediaEvent.PAUSE))
        assertNull(mapping.sceneFor(MediaEvent.STOP))
    }

    @Test
    fun `a named scene is found by its phrase whatever the case`() {
        val movie = NamedScene("Movie night", EntityId("scene.movie"), listOf(Command.Launch("com.netflix.mediaclient")))
        assertEquals(movie, listOf(movie).named(" movie NIGHT "))
        assertNull(listOf(movie).named("game night"))
    }
}
