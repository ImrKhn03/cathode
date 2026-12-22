package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightSoundTest {
    @Test
    fun `off means no processing at all, so the sound is untouched`() {
        assertNull(nightTuning(NightSound.OFF))
    }

    @Test
    fun `strong squeezes loud scenes harder than light, from a lower threshold`() {
        val light = nightTuning(NightSound.LIGHT)!!
        val strong = nightTuning(NightSound.STRONG)!!
        assertTrue(strong.ratio > light.ratio)
        assertTrue(strong.thresholdDb < light.thresholdDb)
    }

    @Test
    fun `both lift the speech band and pull down the rumble below it`() {
        for (level in listOf(NightSound.LIGHT, NightSound.STRONG)) {
            val tuning = nightTuning(level)!!
            assertTrue(tuning.dialogueGainDb > 0)
            assertTrue(tuning.rumbleCutDb < 0)
            assertTrue(tuning.dialogueLowHz in 300f..1_500f && tuning.dialogueHighHz in 3_000f..5_000f)
        }
    }

    @Test
    fun `the limiter sits below full scale, so the lifted speech never clips`() {
        for (level in listOf(NightSound.LIGHT, NightSound.STRONG)) {
            assertTrue(nightTuning(level)!!.limiterDb < 0)
        }
    }

    @Test
    fun `quiet passages come up by about what compression takes off loud ones`() {
        val tuning = nightTuning(NightSound.STRONG)!!
        val takenOffAtZeroDb = -tuning.thresholdDb * (1 - 1 / tuning.ratio)
        assertTrue(tuning.makeUpGainDb in takenOffAtZeroDb / 3..takenOffAtZeroDb)
    }

    @Test
    fun `stored names read back, and an unknown one means off`() {
        assertEquals(NightSound.STRONG, NightSound.parse("STRONG"))
        assertEquals(NightSound.OFF, NightSound.parse("loud"))
        assertEquals(NightSound.OFF, NightSound.parse(null))
    }
}
