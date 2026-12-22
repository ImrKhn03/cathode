package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureRulesTest {
    @Test
    fun `a secret is kept as long as it is one unbroken word`() {
        assertNull(keyProblem(KeyName.ANTHROPIC_KEY, "sk-ant-abc123"))
        assertNotNull(keyProblem(KeyName.ANTHROPIC_KEY, "  "))
        assertNotNull(keyProblem(KeyName.ANTHROPIC_KEY, "two words"))
        assertNotNull(keyProblem(KeyName.OPENAI_KEY, "line\nbreak"))
        assertNotNull(keyProblem(KeyName.TMDB_KEY, "x".repeat(3000)))
    }

    @Test
    fun `the score feed must be https`() {
        assertNull(keyProblem(KeyName.SCORE_FEED_URL, "https://example.org/scores.json"))
        assertNotNull(keyProblem(KeyName.SCORE_FEED_URL, "http://example.org/scores.json"))
        assertNotNull(keyProblem(KeyName.SCORE_FEED_URL, "https://user:pw@example.org/scores.json"))
        assertNotNull(keyProblem(KeyName.SCORE_FEED_URL, "file:///sdcard/scores.json"))
    }

    @Test
    fun `a model server may use plain http only on the home network`() {
        assertNull(keyProblem(KeyName.OPENAI_BASE_URL, "https://api.openai.com/v1"))
        assertNull(keyProblem(KeyName.OPENAI_BASE_URL, "http://192.168.1.20:11434/v1"))
        assertNull(keyProblem(KeyName.OPENAI_BASE_URL, "http://nas.local:8080/v1"))
        assertNotNull(keyProblem(KeyName.OPENAI_BASE_URL, "http://example.org/v1"))
        assertNotNull(keyProblem(KeyName.OPENAI_BASE_URL, "ftp://192.168.1.20/v1"))
    }

    @Test
    fun `wire names find their key`() {
        assertEquals(KeyName.TMDB_KEY, KeyName.ofWire("tmdb.key"))
        assertNull(KeyName.ofWire("tmdb"))
        assertEquals(KeyName.entries.size, KeyName.entries.map { it.wire }.toSet().size)
    }

    @Test
    fun `private hosts are the home network`() {
        assertTrue(isPrivateHost("10.0.0.4"))
        assertTrue(isPrivateHost("172.20.1.1"))
        assertTrue(isPrivateHost("localhost"))
        assertFalse(isPrivateHost("172.32.1.1"))
        assertFalse(isPrivateHost("8.8.8.8"))
        assertFalse(isPrivateHost("192.168.1"))
        assertFalse(isPrivateHost("example.org"))
    }

    @Test
    fun `the guest link uses the wifi address and never loopback`() {
        assertEquals("192.168.1.7", lanAddress(listOf("127.0.0.1", "100.70.1.2", "192.168.1.7")))
        assertNull(lanAddress(listOf("127.0.0.1", "169.254.3.3", "100.70.1.2")))
    }

    @Test
    fun `only verified https listings are installed`() {
        assertNull(apkRouteProblem("https://example.org/app.apk", verified = true))
        assertNotNull(apkRouteProblem("https://example.org/app.apk", verified = false))
        assertNotNull(apkRouteProblem("http://example.org/app.apk", verified = true))
    }

    @Test
    fun `an apk starts like a zip`() {
        assertTrue(looksLikeApk(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 20)))
        assertFalse(looksLikeApk("<html>".encodeToByteArray()))
        assertFalse(looksLikeApk(byteArrayOf('P'.code.toByte(), 'K'.code.toByte())))
    }

    @Test
    fun `sha256 is lower case hex`() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256Hex("abc".encodeToByteArray()))
        assertTrue(sameHash(" BA7816BF ", "ba7816bf"))
        assertFalse(sameHash("ba7816bf", "ba7816be"))
    }

    @Test
    fun `an update is refused unless hash package and signer all match`() {
        val signers = setOf("aa")
        assertNull(updateApkProblem("ab", "AB", "tv.app", "tv.app", signers, signers))
        assertNotNull(updateApkProblem(null, "ab", "tv.app", "tv.app", signers, signers))
        assertNotNull(updateApkProblem("ab", "cd", "tv.app", "tv.app", signers, signers))
        assertNotNull(updateApkProblem("ab", "ab", "tv.app", "other.app", signers, signers))
        assertNotNull(updateApkProblem("ab", "ab", "tv.app", null, signers, signers))
        assertNotNull(updateApkProblem("ab", "ab", "tv.app", "tv.app", signers, setOf("bb")))
        assertNotNull(updateApkProblem("ab", "ab", "tv.app", "tv.app", signers, setOf("aa", "bb")))
        assertNotNull(updateApkProblem("ab", "ab", "tv.app", "tv.app", emptySet(), emptySet()))
    }

    @Test
    fun `a percentage becomes the nearest volume step`() {
        assertEquals(0, volumeStepFor(0, 15))
        assertEquals(15, volumeStepFor(100, 15))
        assertEquals(8, volumeStepFor(50, 15))
        assertEquals(15, volumeStepFor(140, 15))
        assertEquals(0, volumeStepFor(-5, 15))
    }

    @Test
    fun `a swipe up drags from below the middle to above it`() {
        val stroke = swipeAcross(StrokeDirection.UP, 1000, 2000)
        assertEquals(ScreenStroke(500f, 1500f, 500f, 500f), stroke)
        val left = swipeAcross(StrokeDirection.LEFT, 1000, 2000)
        assertEquals(ScreenStroke(750f, 1000f, 250f, 1000f), left)
    }

    @Test
    fun `items are counted in reading order`() {
        val boxes = listOf(
            Box(500, 100, 700, 200),
            Box(100, 110, 300, 210),
            Box(100, 400, 300, 500),
            Box(500, 395, 700, 495),
        )
        assertEquals(listOf(1, 0, 2, 3), readingOrder(boxes))
        assertEquals(emptyList<Int>(), readingOrder(emptyList()))
    }

    @Test
    fun `quiz json is read strictly`() {
        val text = """```json
            {"questions":[
              {"question":"Capital of France?","choices":["Paris","Rome"],"answer":0},
              {"question":"No answer","choices":["a","b"]},
              {"question":"Text answer","choices":["a","b"],"answer":"1"},
              {"question":"Bad choice","choices":["a",2],"answer":0}
            ]}
        ```"""
        assertEquals(listOf(QuizDraft("Capital of France?", listOf("Paris", "Rome"), 0)), parseQuizJson(text))
        assertEquals(emptyList<QuizDraft>(), parseQuizJson("Here are your questions!"))
        assertEquals(emptyList<QuizDraft>(), parseQuizJson("[1,2]"))
    }

    @Test
    fun `what is playing is matched to a catalogue title`() {
        assertEquals(1, bestTitleMatch("The Matrix", listOf("The Matrix Reloaded", "The Matrix")))
        assertEquals(0, bestTitleMatch("Dark: Season 2 Episode 3", listOf("Dark", "Darkness Falls")))
        assertNull(bestTitleMatch("Some home video", listOf("Home", "Video Nasty")))
        assertNull(bestTitleMatch("  ", listOf("Dark")))
    }

    @Test
    fun `season and episode are read from a title`() {
        assertEquals(EpisodeMark(2, 5), episodeOf("Dark S2 E5"))
        assertEquals(EpisodeMark(2, 5), episodeOf("Dark - S02E05 - Lost and Found"))
        assertEquals(EpisodeMark(1, 10), episodeOf("s1:e10 The End"))
        assertNull(episodeOf("Mass Effect"))
        assertNull(episodeOf("Cars 3"))
    }

    @Test
    fun `lyrics sit beside the song`() {
        assertEquals("/music/a/song.lrc", lrcSibling("/music/a/song.mp3"))
        assertEquals("/music/song.lrc", lrcSibling("/music/song"))
        assertEquals(listOf("Queen - Under Pressure.lrc", "Under Pressure.lrc"), lyricsFileNames("Under Pressure", "Queen"))
        assertEquals(listOf("AC DC - Back.lrc", "Back.lrc"), lyricsFileNames("Back", "AC/DC"))
        assertEquals(emptyList<String>(), lyricsFileNames(" ", "Queen"))
    }

    @Test
    fun `screen time starts again each day`() {
        val monday = DayUsage().adding("2026-12-21", "kid", 60_000).adding("2026-12-21", "kid", 30_000)
        assertEquals(90_000, monday.usedMs("2026-12-21", "kid"))
        assertEquals(0, monday.usedMs("2026-12-21", "other"))
        assertEquals(0, monday.usedMs("2026-12-22", "kid"))
        assertEquals(5_000, monday.adding("2026-12-22", "kid", 5_000).usedMs("2026-12-22", "kid"))
    }

    @Test
    fun `a wav header describes mono 16 bit audio`() {
        val header = wavHeader(pcmBytes = 32_000, sampleRate = 16_000)
        assertEquals(WAV_HEADER_BYTES, header.size)
        assertEquals("RIFF", header.copyOfRange(0, 4).decodeToString())
        assertEquals("WAVE", header.copyOfRange(8, 12).decodeToString())
        assertArrayEquals(byteArrayOf(0x24, 0x7D, 0, 0), header.copyOfRange(4, 8))
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x3E, 0, 0), header.copyOfRange(24, 28))
        assertArrayEquals(byteArrayOf(0, 0x7D, 0, 0), header.copyOfRange(40, 44))
    }

    @Test
    fun `loudness is the rms of the samples`() {
        assertEquals(0, loudness(ByteArray(64)))
        val loud = ByteArray(8) { if (it % 2 == 0) 0x00 else 0x10 }
        assertEquals(4096, loudness(loud))
        val negative = byteArrayOf(0x00, 0xF0.toByte(), 0x00, 0xF0.toByte())
        assertEquals(4096, loudness(negative))
        assertEquals(0, loudness(ByteArray(0)))
    }

    @Test
    fun `listening stops a moment after the speaker does`() {
        val endpointer = Endpointer(speechLevel = 900, trailingSilenceMs = 300, leadingSilenceMs = 1_000, maxMs = 5_000)
        assertFalse(endpointer.feed(100, 100))
        assertFalse(endpointer.feed(2_000, 100))
        assertFalse(endpointer.feed(100, 100))
        assertFalse(endpointer.feed(100, 100))
        assertTrue(endpointer.feed(100, 100))
        assertTrue(endpointer.heardSpeech)
    }

    @Test
    fun `listening gives up when nobody speaks and never runs past its limit`() {
        val silent = Endpointer(leadingSilenceMs = 300, maxMs = 5_000)
        assertFalse(silent.feed(0, 100))
        assertFalse(silent.feed(0, 100))
        assertTrue(silent.feed(0, 100))
        assertFalse(silent.heardSpeech)
        val talker = Endpointer(maxMs = 300)
        assertFalse(talker.feed(5_000, 100))
        assertFalse(talker.feed(5_000, 100))
        assertTrue(talker.feed(5_000, 100))
    }
}
