package io.github.imrkhn03.cathode.adapters

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceAliasesTest {
    private val catalogue = AdapterLoader.builtIn()

    private val installed = listOf(
        app("com.netflix.mediaclient", "Netflix"),
        app("com.amazon.avod.thirdpartyclient", "Prime Video"),
        app("in.startv.hotstar", "JioHotstar"),
        app("com.spotify.tv.android", "Spotify"),
        app("com.google.android.youtube", "YouTube"),
        app("org.xbmc.kodi", "Kodi"),
        app("com.example.notes", "Field Notes"),
    )

    private fun heard(spoken: String): String? = resolveSpokenApp(spoken, installed, catalogue)

    @Test
    fun `an app is found by its name`() {
        assertEquals("com.netflix.mediaclient", heard("Netflix"))
    }

    @Test
    fun `case, spacing and punctuation make no difference`() {
        assertEquals("com.google.android.youtube", heard("you tube"))
        assertEquals("com.google.android.youtube", heard("YOUTUBE"))
        assertEquals("in.startv.hotstar", heard(" Jio-Hotstar! "))
        assertEquals("com.amazon.avod.thirdpartyclient", heard("primevideo"))
    }

    @Test
    fun `an app is found by a voice alias from the catalogue`() {
        assertEquals("com.amazon.avod.thirdpartyclient", heard("Amazon Prime"))
        assertEquals("com.amazon.avod.thirdpartyclient", heard("prime"))
        assertEquals("in.startv.hotstar", heard("hot star"))
        assertEquals("org.xbmc.kodi", heard("Cody"))
    }

    @Test
    fun `aliases also reach the tv build of an app`() {
        assertEquals("com.spotify.tv.android", heard("spotify music"))
    }

    @Test
    fun `an app outside the catalogue is found by its own label`() {
        assertEquals("com.example.notes", heard("field notes"))
    }

    @Test
    fun `a slightly misheard name still finds the closest app`() {
        assertEquals("com.spotify.tv.android", heard("spotifi"))
        assertEquals("com.netflix.mediaclient", heard("netflex"))
        assertEquals("in.startv.hotstar", heard("jio hot stars"))
    }

    @Test
    fun `an exact name wins over a near one`() {
        val twins = listOf(app("com.example.maxi", "Maxi"), app("com.example.max", "Max"))
        assertEquals("com.example.max", resolveSpokenApp("max", twins, catalogue))
        assertEquals("com.example.maxi", resolveSpokenApp("maxi", twins, catalogue))
    }

    @Test
    fun `words that are not close to any app find nothing`() {
        assertNull(heard("banana"))
        assertNull(heard("weather"))
        assertNull(heard("net"))
    }

    @Test
    fun `silence and punctuation alone find nothing`() {
        assertNull(heard(""))
        assertNull(heard("  ?! "))
    }

    @Test
    fun `an app that is not installed is never the answer`() {
        assertNull(heard("Plex"))
        assertNull(resolveSpokenApp("Netflix", emptyList(), catalogue))
    }
}
