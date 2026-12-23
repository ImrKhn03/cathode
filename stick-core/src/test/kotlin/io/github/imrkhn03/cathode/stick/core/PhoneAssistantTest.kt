package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneAssistantTest {
    private val google = "com.google.android.googlequicksearchbox"
    private val gemini = "$google/com.google.android.apps.search.assistant.surfaces.voice.robin.main.MainActivity"

    private fun listing(vararg rows: String) = rows.joinToString("\n\n")

    private fun row(id: Int, display: Int, activity: String, visible: Boolean, word: String = "RootTask") =
        "$word id=$id bounds=[0,0][2560,1440] displayId=$display userId=0\n" +
            "  configuration={1.0 310mcc260mnc [en_IN] ldltr sw720dp}\n" +
            "  taskId=$id: $activity bounds=[0,0][2560,1440] userId=0 visible=$visible topActivity=ComponentInfo{$activity}"

    @Test
    fun `the assistant setting names the app that answers`() {
        assertEquals(google, assistantPackage("$google/com.google.android.voiceinteraction.GsaVoiceInteractionService\n"))
    }

    @Test
    fun `a phone with no assistant has none to open`() {
        assertNull(assistantPackage("null"))
        assertNull(assistantPackage(""))
    }

    @Test
    fun `the open screens are read with their display and whether they show`() {
        val tasks = openTasks(
            listing(
                row(168, 13, "io.github.imrkhn03.cathode/io.github.imrkhn03.cathode.tv.TvActivity", true),
                row(142, 0, gemini, true),
                row(153, 13, "com.spotify.music/com.spotify.music.MainActivity", false),
            ),
        )

        assertEquals(
            listOf(
                OpenTask(168, 13, "io.github.imrkhn03.cathode", true),
                OpenTask(142, 0, google, true),
                OpenTask(153, 13, "com.spotify.music", false),
            ),
            tasks,
        )
    }

    @Test
    fun `an older Android that calls them stacks reads the same`() {
        assertEquals(listOf(OpenTask(7, 0, google, true)), openTasks(row(7, 0, gemini, true, word = "Stack")))
    }

    @Test
    fun `an assistant that opened on the phone's own screen is carried to the TV`() {
        val tasks = listOf(OpenTask(168, 13, "io.github.imrkhn03.cathode", true), OpenTask(142, 0, google, true))

        assertEquals(AssistantPlace.Elsewhere(142), assistantPlace(tasks, google, tvDisplay = 13))
    }

    @Test
    fun `an assistant showing on the TV stays where it is`() {
        val tasks = listOf(OpenTask(142, 13, google, true), OpenTask(168, 13, "io.github.imrkhn03.cathode", false))

        assertEquals(AssistantPlace.OnTv, assistantPlace(tasks, google, tvDisplay = 13))
    }

    @Test
    fun `an assistant left behind another app on the TV has not opened yet`() {
        val tasks = listOf(OpenTask(142, 13, google, false), OpenTask(168, 13, "io.github.imrkhn03.cathode", true))

        assertEquals(AssistantPlace.NotOpen, assistantPlace(tasks, google, tvDisplay = 13))
    }

    @Test
    fun `a mirrored TV shows the phone's own screen, so nothing is carried`() {
        assertEquals(AssistantPlace.OnTv, assistantPlace(listOf(OpenTask(142, 0, google, true)), google, tvDisplay = 0))
    }

    @Test
    fun `another app on the phone's screen is left alone`() {
        val tasks = listOf(OpenTask(167, 0, "io.github.imrkhn03.cathode", true))

        assertEquals(AssistantPlace.NotOpen, assistantPlace(tasks, google, tvDisplay = 13))
    }

    @Test
    fun `Google's assistant goes by the name people know`() {
        assertEquals("Gemini", assistantName(google, label = "Google"))
        assertEquals("Bixby", assistantName("com.samsung.android.bixby.agent", label = "Bixby"))
    }
}

class AssistantBusyTest {
    private val google = "com.google.android.googlequicksearchbox"

    private val focusHeld = """
        Audio Focus stack entries (last is top of stack):
          source:android.os.BinderProxy@e6adb46 -- pack: com.google.android.youtube -- client: a@1 -- gain: GAIN -- flags:  -- loss: LOSS_TRANSIENT -- uid: 10239
          source:android.os.BinderProxy@72e107 -- pack: $google -- client: a@2 -- gain: GAIN_TRANSIENT_EXCLUSIVE -- flags:  -- loss: none -- uid: 10228
    """.trimIndent()

    private val listening = """
        RecordActivityMonitor dump time: 11:23:59 am
        riid 2583; active? true
          session:1745 -- source client=VOICE_RECOGNITION, dev=1ch 16000Hz -- uid:10228 -- patch:481 -- pack:$google -- format client=1ch
    """.trimIndent()

    private val quiet = """
        Audio Focus stack entries (last is top of stack):
          source:android.os.BinderProxy@e6adb46 -- pack: com.google.android.youtube -- client: a@1 -- gain: GAIN -- flags:  -- loss: none -- uid: 10239
        12-23 05:31:34:537 focus requester:a@3 in uid:10228 pack:$google died
          AudioPlaybackConfiguration piid:103 deviceId:0 type:android.media.SoundPool u/pid:10228/6648 state:idle attr:AudioAttributes: usage=USAGE_ASSISTANT
        RecordActivityMonitor dump time: 11:24:10 am
        riid 2583; active? false
          session:1745 -- source client=VOICE_RECOGNITION, dev=1ch 16000Hz -- uid:10228 -- patch:481 -- pack:$google -- format client=1ch
        12-23 05:51:45:379 rec stop riid:2551 uid:10228 session:1721 src:VOICE_RECOGNITION not silenced pack:$google
    """.trimIndent()

    @Test
    fun `an assistant holding the sound is busy`() {
        assertEquals(true, assistantBusy(focusHeld, google, uid = 10228))
    }

    @Test
    fun `an assistant with the microphone open is busy`() {
        assertEquals(true, assistantBusy(listening, google, uid = 10228))
    }

    @Test
    fun `an assistant that is speaking is busy`() {
        val speaking = "  AudioPlaybackConfiguration piid:7 deviceId:3 type:android.media.AudioTrack u/pid:10228/900 state:started attr:AudioAttributes: usage=USAGE_ASSISTANT"

        assertEquals(true, assistantBusy(speaking, google, uid = 10228))
    }

    @Test
    fun `past events, closed microphones and silent players do not count`() {
        assertEquals(false, assistantBusy(quiet, google, uid = 10228))
    }

    @Test
    fun `another app's sound is not the assistant's`() {
        val other = "  AudioPlaybackConfiguration piid:7 deviceId:3 type:android.media.AudioTrack u/pid:10239/900 state:started attr:AudioAttributes: usage=USAGE_MEDIA"

        assertEquals(false, assistantBusy(other, google, uid = 10228))
    }
}

class AssistantWatchTest {
    private val before = "io.github.imrkhn03.cathode"

    @Test
    fun `it stays while it listens or speaks`() {
        val watch = AssistantWatch(openedMs = 0, scene = before)

        assertEquals(false, watch.finished(60_000, AssistantState.BUSY, lastInputMs = 0, scene = before))
    }

    @Test
    fun `once it has changed what the TV shows or plays it goes after a moment`() {
        val watch = AssistantWatch(openedMs = 0, scene = before)
        watch.finished(5_000, AssistantState.BUSY, lastInputMs = 0, scene = before)

        assertEquals(false, watch.finished(7_000, AssistantState.IDLE, lastInputMs = 0, scene = "com.spotify.music"))
        assertEquals(true, watch.finished(9_000, AssistantState.IDLE, lastInputMs = 0, scene = "com.spotify.music"))
    }

    @Test
    fun `music that only stopped while it listened is not its work`() {
        val watch = AssistantWatch(openedMs = 0, scene = before)
        watch.finished(5_000, AssistantState.BUSY, lastInputMs = 0, scene = "paused")
        watch.finished(6_000, AssistantState.IDLE, lastInputMs = 0, scene = "paused")

        assertEquals(false, watch.finished(10_000, AssistantState.IDLE, lastInputMs = 0, scene = before))
    }

    @Test
    fun `an answer stays long enough to read`() {
        val watch = AssistantWatch(openedMs = 0, scene = before)
        watch.finished(5_000, AssistantState.BUSY, lastInputMs = 0, scene = before)

        assertEquals(false, watch.finished(30_000, AssistantState.IDLE, lastInputMs = 0, scene = before))
        assertEquals(true, watch.finished(35_000, AssistantState.IDLE, lastInputMs = 0, scene = before))
    }

    @Test
    fun `a key press keeps it`() {
        val watch = AssistantWatch(openedMs = 0, scene = before)
        watch.finished(5_000, AssistantState.BUSY, lastInputMs = 0, scene = before)

        assertEquals(false, watch.finished(50_000, AssistantState.IDLE, lastInputMs = 40_000, scene = before))
        assertEquals(true, watch.finished(70_000, AssistantState.IDLE, lastInputMs = 40_000, scene = before))
    }

    @Test
    fun `one nobody speaks to goes too`() {
        val watch = AssistantWatch(openedMs = 0, scene = before)

        assertEquals(true, watch.finished(30_000, AssistantState.IDLE, lastInputMs = 0, scene = before))
    }

    @Test
    fun `a report from the shell reads back as it was written`() {
        assertEquals(AssistantReport(AssistantState.IDLE, "com.spotify.music"), assistantReport(AssistantReport(AssistantState.IDLE, "com.spotify.music").wire()))
        assertEquals(AssistantReport(AssistantState.GONE, null), assistantReport(AssistantReport(AssistantState.GONE, null).wire()))
        assertNull(assistantReport("nonsense"))
    }
}
