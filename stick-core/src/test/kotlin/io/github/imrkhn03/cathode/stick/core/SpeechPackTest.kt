package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechPackTest {
    @Test
    fun `the phone's own language is used when its pack is on the phone`() {
        assertEquals(SpeechPack.Use("en-IN"), speechPack("en-IN", installed = listOf("en-US", "en-IN"), pending = emptyList(), downloadable = emptyList()))
    }

    @Test
    fun `another region of the same language stands in when the exact one is missing`() {
        assertEquals(SpeechPack.Use("en-US"), speechPack("en-IN", installed = listOf("hi-IN", "en-US"), pending = emptyList(), downloadable = listOf("en-IN")))
        assertEquals("letter case does not matter", SpeechPack.Use("en-us"), speechPack("EN-in", installed = listOf("en-us"), pending = emptyList(), downloadable = emptyList()))
    }

    @Test
    fun `a pack already on its way is waited for, not asked for twice`() {
        assertEquals(SpeechPack.Downloading("en-IN"), speechPack("en-IN", installed = listOf("hi-IN"), pending = listOf("en-IN"), downloadable = listOf("en-IN", "en-US")))
    }

    @Test
    fun `a missing pack is asked for, the phone's own region first`() {
        assertEquals(SpeechPack.Download("en-IN"), speechPack("en-IN", installed = emptyList(), pending = emptyList(), downloadable = listOf("en-US", "en-IN")))
        assertEquals(SpeechPack.Download("en-US"), speechPack("en-IN", installed = emptyList(), pending = emptyList(), downloadable = listOf("de-DE", "en-US")))
    }

    @Test
    fun `a language the phone cannot recognise at all has no pack`() {
        assertEquals(SpeechPack.None, speechPack("gu-IN", installed = listOf("en-US"), pending = emptyList(), downloadable = listOf("hi-IN")))
    }
}
