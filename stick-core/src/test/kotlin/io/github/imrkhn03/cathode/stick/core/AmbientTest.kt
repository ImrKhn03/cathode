package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientTest {
    @Test
    fun `the defaults are valid and show art and generated light`() {
        val settings = AmbientSettings().validated()
        assertEquals(listOf(AmbientSource.ART, AmbientSource.SHADER), settings.sources)
    }

    @Test
    fun `settings that make no sense are refused with a reason`() {
        assertThrows(IllegalArgumentException::class.java) { AmbientSettings(sources = emptyList()).validated() }
        assertThrows(IllegalArgumentException::class.java) { AmbientSettings(slideSeconds = 5).validated() }
        assertThrows(IllegalArgumentException::class.java) { AmbientSettings(weather = Place("Nowhere", 120.0, 0.0)).validated() }
        assertThrows(IllegalArgumentException::class.java) { AmbientSettings(sources = listOf(AmbientSource.WEB_ALBUM)).validated() }
        assertThrows(IllegalArgumentException::class.java) { AmbientSettings(webAlbumUrl = "http://photos.example.com/").validated() }
    }

    @Test
    fun `a repeated source counts once`() {
        val settings = AmbientSettings(sources = listOf(AmbientSource.ART, AmbientSource.ART, AmbientSource.SHADER)).validated()
        assertEquals(listOf(AmbientSource.ART, AmbientSource.SHADER), settings.sources)
    }

    @Test
    fun `a web album may be anywhere over https but only on the home network over http`() {
        assertTrue(albumAddressAllowed("https://photos.example.com/album"))
        assertTrue(albumAddressAllowed("http://192.168.1.20:8080/photos/"))
        assertTrue(albumAddressAllowed("http://nas.local/photos/"))
        assertFalse(albumAddressAllowed("http://photos.example.com/album"))
        assertFalse(albumAddressAllowed("file:///sdcard/DCIM"))
        assertFalse(albumAddressAllowed("not a url"))
    }

    @Test
    fun `current weather and today's range are read from the forecast`() {
        val json = """{"current":{"time":"2026-12-21T10:00","temperature_2m":6.4,"weather_code":61},
            "daily":{"time":["2026-12-21"],"temperature_2m_max":[8.1],"temperature_2m_min":[2.3]}}"""
        assertEquals(Weather(6.4, 61, 8.1, 2.3), parseWeather(json))
        assertEquals(Weather(6.4, 61, null, null), parseWeather("""{"current":{"temperature_2m":6.4,"weather_code":61}}"""))
        assertNull(parseWeather("""{"error":true,"reason":"bad"}"""))
        assertNull(parseWeather("not json"))
    }

    @Test
    fun `weather codes become plain words`() {
        assertEquals("Clear", skyWords(skyOf(0)))
        assertEquals("Partly cloudy", skyWords(skyOf(2)))
        assertEquals("Fog", skyWords(skyOf(45)))
        assertEquals("Rain", skyWords(skyOf(81)))
        assertEquals("Snow", skyWords(skyOf(73)))
        assertEquals("Thunderstorm", skyWords(skyOf(95)))
    }

    @Test
    fun `place search results are named town, region, country`() {
        val json = """{"results":[
            {"name":"Pune","latitude":18.52,"longitude":73.85,"admin1":"Maharashtra","country":"India"},
            {"name":"Paris","latitude":48.85,"longitude":2.35,"admin1":"Paris","country":"France"},
            {"name":"Broken"}]}"""
        assertEquals(
            listOf(Place("Pune, Maharashtra, India", 18.52, 73.85), Place("Paris, France", 48.85, 2.35)),
            parsePlaces(json),
        )
        assertEquals(emptyList<Place>(), parsePlaces("""{"generationtime_ms":0.1}"""))
        assertTrue(placeSearchUrl("São Paulo").endsWith("name=S%C3%A3o+Paulo"))
    }

    @Test
    fun `wide public-domain paintings become large picture links and tall ones are skipped`() {
        val json = """{"info":{"total":3964},"data":[
            {"id":1,"title":"The Brook","creators":[{"description":"Paul Cezanne (French, 1839–1906)"}],
             "share_license_status":"CC0","images":{"web":{"url":"https://openaccess-cdn.clevelandart.org/1958.20/1958.20_web.jpg","width":"900","height":"651"},
             "print":{"url":"https://openaccess-cdn.clevelandart.org/1958.20/1958.20_print.jpg","width":"3400","height":"2460"}}},
            {"id":2,"title":"Samson and Delilah","creators":[{"description":"Gerrit van Honthorst (Dutch, 1592–1656)"}],
             "share_license_status":"CC0","images":{"print":{"url":"https://openaccess-cdn.clevelandart.org/1968.23/1968.23_print.jpg","width":"2459","height":"3400"}}},
            {"id":3,"title":"Copyrighted","creators":[],"share_license_status":"Copyrighted",
             "images":{"print":{"url":"https://openaccess-cdn.clevelandart.org/x/x_print.jpg","width":"3400","height":"2000"}}},
            {"id":4,"title":"Elsewhere","creators":[],"share_license_status":"CC0",
             "images":{"print":{"url":"https://example.com/x_print.jpg","width":"3400","height":"2000"}}},
            {"id":5,"title":"Unknown hand","creators":[],"share_license_status":"CC0",
             "images":{"print":{"url":"https://openaccess-cdn.clevelandart.org/1916.1/1916.1_print.jpg","width":"3400","height":"1900"}}}]}"""
        assertEquals(
            listOf(
                Artwork("The Brook", "Paul Cezanne", "https://openaccess-cdn.clevelandart.org/1958.20/1958.20_print.jpg"),
                Artwork("Unknown hand", null, "https://openaccess-cdn.clevelandart.org/1916.1/1916.1_print.jpg"),
            ),
            parseArtworks(json),
        )
        assertEquals(emptyList<Artwork>(), parseArtworks("not json"))
        assertTrue(artSearchUrl(1).contains("skip=0&"))
        assertTrue(artSearchUrl(3).contains("skip=120&"))
        assertTrue(artSearchUrl(999).contains("skip=2940&"))
    }

    @Test
    fun `a plain list of links becomes an album`() {
        val text = "https://cdn.example.com/a.jpg\n\n# a comment\nhttps://cdn.example.com/clip.MP4\nhttps://cdn.example.com/notes.txt"
        assertEquals(
            listOf(AlbumItem("https://cdn.example.com/a.jpg", false), AlbumItem("https://cdn.example.com/clip.MP4", true)),
            parseWebAlbum(text, "https://cdn.example.com/list.txt"),
        )
    }

    @Test
    fun `a folder page from a NAS is read, with relative links resolved`() {
        val html = """<html><body><a href="../">Parent</a><a href="Beach%202024.jpg">Beach</a>
            <a href='sub/video.mp4'>v</a><a href="readme.md">r</a><a href="Beach%202024.jpg">again</a>
            <a href="http://evil.example.com/x.jpg">x</a></body></html>"""
        assertEquals(
            listOf(
                AlbumItem("http://192.168.1.20/photos/Beach%202024.jpg", false),
                AlbumItem("http://192.168.1.20/photos/sub/video.mp4", true),
            ),
            parseWebAlbum(html, "http://192.168.1.20/photos/"),
        )
    }

    @Test
    fun `the picture dims as the room gets dark`() {
        assertEquals(0f, nightLevel(null))
        assertEquals(0f, nightLevel(300f))
        assertEquals(0f, nightLevel(40f))
        assertEquals(1f, nightLevel(1f))
        assertEquals(1f, nightLevel(0f))
        val dusk = nightLevel(9f)
        assertTrue(dusk in 0.4f..0.6f)
        assertTrue(nightLevel(5f) > dusk)
    }
}
