package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundShapeTest {
    @Test
    fun `with night mode and the boost both off the sound is left alone`() {
        assertNull(soundShape(NightSound.OFF, VolumeBoost.OFF))
    }

    @Test
    fun `the boost alone lifts quiet sound by its full amount and leaves the loudest peaks where they were`() {
        for (boost in VolumeBoost.entries - VolumeBoost.OFF) {
            val shape = checkNotNull(soundShape(NightSound.OFF, boost))
            val squeeze = checkNotNull(shape.squeeze)
            assertNull(shape.night)
            assertEquals("quiet speech under $boost", -40f + boost.gainDb, squeeze.levelOut(-40f), 0.01f)
            assertEquals("a full-scale peak under $boost", 0f, squeeze.levelOut(0f), 0.01f)
            assertEquals("the lift is made by the squeeze, not by driving the limiter", 0f, shape.inputGainDb, 0f)
        }
    }

    @Test
    fun `every step up is louder on ordinary music, which already sits near the top`() {
        val music = -14f
        val levels = VolumeBoost.entries.map { boost -> soundShape(NightSound.OFF, boost)?.squeeze?.levelOut(music) ?: music }
        for ((quieter, louder) in levels.zipWithNext()) assertTrue("$levels", louder >= quieter + 1f)
    }

    @Test
    fun `the steps past the first two squeeze harder, and never more than four to one`() {
        val ratios = VolumeBoost.entries.drop(1).map { checkNotNull(checkNotNull(soundShape(NightSound.OFF, it)).squeeze).ratio }
        assertEquals(listOf(2f, 2f, 3f, 4f), ratios)
    }

    @Test
    fun `the boost squeezes gently, two to one, instead of flattening the music`() {
        val squeeze = checkNotNull(checkNotNull(soundShape(NightSound.OFF, VolumeBoost.LOUDEST)).squeeze)
        assertEquals(2f, squeeze.ratio, 0f)
        assertTrue("a slow enough release not to pump", squeeze.releaseMs >= 150f)
    }

    @Test
    fun `night mode and the boost work together`() {
        val shape = soundShape(NightSound.STRONG, VolumeBoost.LOUDEST)!!
        assertEquals(nightTuning(NightSound.STRONG), shape.night)
        assertEquals(12f, shape.boostDb, 0f)
        assertNotNull(soundShape(NightSound.LIGHT, VolumeBoost.OFF)?.night)
        assertEquals(0f, soundShape(NightSound.LIGHT, VolumeBoost.OFF)!!.boostDb, 0f)
    }

    @Test
    fun `a boosted sound is always held under full scale so it cannot clip`() {
        for (boost in VolumeBoost.entries) for (night in NightSound.entries) {
            soundShape(night, boost)?.let { assertTrue("$night $boost", it.limiterDb < 0f) }
        }
    }

    @Test
    fun `an unknown saved boost means off`() {
        assertEquals(VolumeBoost.OFF, VolumeBoost.parse("TURBO"))
        assertEquals(VolumeBoost.OFF, VolumeBoost.parse(null))
        assertEquals(VolumeBoost.LOUDEST, VolumeBoost.parse("LOUDEST"))
    }

    @Test
    fun `volume up at the top steps into the boost, and stops at the loudest`() {
        val climbed = generateSequence(VolumeBoost.OFF) { boost ->
            (volumeMove(up = true, level = 15, max = 15, muted = false, boost = boost) as? VolumeMove.Boost)?.to
        }.toList()
        assertEquals(listOf(0f, 6f, 12f, 18f, 24f), climbed.map { it.gainDb })
        assertEquals(VolumeMove.Stream, volumeMove(up = true, level = 15, max = 15, muted = false, boost = climbed.last()))
    }

    @Test
    fun `volume up below the top, or while muted, is an ordinary volume step`() {
        assertEquals(VolumeMove.Stream, volumeMove(up = true, level = 9, max = 15, muted = false, boost = VolumeBoost.OFF))
        assertEquals("unmuting comes first", VolumeMove.Stream, volumeMove(up = true, level = 15, max = 15, muted = true, boost = VolumeBoost.OFF))
    }

    @Test
    fun `volume down takes the boost off before it lowers the volume`() {
        assertEquals(VolumeMove.Boost(VolumeBoost.LOUDER), volumeMove(up = false, level = 15, max = 15, muted = false, boost = VolumeBoost.LOUDEST))
        assertEquals(VolumeMove.Boost(VolumeBoost.OFF), volumeMove(up = false, level = 15, max = 15, muted = false, boost = VolumeBoost.LOUDER))
        assertEquals(VolumeMove.Stream, volumeMove(up = false, level = 15, max = 15, muted = false, boost = VolumeBoost.OFF))
        assertEquals("a boost left on from the settings page comes off first", VolumeMove.Boost(VolumeBoost.OFF), volumeMove(up = false, level = 7, max = 15, muted = false, boost = VolumeBoost.LOUDER))
    }
}
