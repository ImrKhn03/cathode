package io.github.imrkhn03.cathode.voice

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FastPathTest {
    @Test
    fun `pause play and resume are understood`() {
        assertEquals(VoiceIntent.Pause, parseFastPath("pause"))
        assertEquals(VoiceIntent.Pause, parseFastPath("pause the movie"))
        assertEquals(VoiceIntent.Play, parseFastPath("play"))
        assertEquals(VoiceIntent.Play, parseFastPath("resume"))
        assertEquals(VoiceIntent.Play, parseFastPath("resume the video"))
    }

    @Test
    fun `volume goes up down and to a spoken or written level`() {
        assertEquals(VoiceIntent.VolumeStep(up = true), parseFastPath("volume up"))
        assertEquals(VoiceIntent.VolumeStep(up = true), parseFastPath("turn it up"))
        assertEquals(VoiceIntent.VolumeStep(up = false), parseFastPath("volume down"))
        assertEquals(VoiceIntent.VolumeStep(up = false), parseFastPath("turn the volume down a bit"))
        assertEquals(VoiceIntent.SetVolume(30), parseFastPath("volume 30 percent"))
        assertEquals(VoiceIntent.SetVolume(30), parseFastPath("set the volume to thirty percent"))
        assertEquals(VoiceIntent.SetVolume(45), parseFastPath("volume forty-five"))
        assertEquals(VoiceIntent.SetVolume(100), parseFastPath("volume to one hundred %"))
    }

    @Test
    fun `a volume level above one hundred is not a fast-path command`() {
        assertNull(parseFastPath("volume 130 percent"))
    }

    @Test
    fun `mute and unmute are kept apart`() {
        assertEquals(VoiceIntent.Mute(true), parseFastPath("mute"))
        assertEquals(VoiceIntent.Mute(true), parseFastPath("mute the tv"))
        assertEquals(VoiceIntent.Mute(false), parseFastPath("unmute"))
    }

    @Test
    fun `open and launch name an app`() {
        assertEquals(VoiceIntent.OpenApp("Hotstar"), parseFastPath("Open Hotstar"))
        assertEquals(VoiceIntent.OpenApp("YouTube Music"), parseFastPath("launch YouTube Music"))
        assertEquals(VoiceIntent.OpenApp("Netflix"), parseFastPath("open the Netflix app"))
    }

    @Test
    fun `back and home are understood`() {
        assertEquals(VoiceIntent.Back, parseFastPath("back"))
        assertEquals(VoiceIntent.Back, parseFastPath("go back"))
        assertEquals(VoiceIntent.Home, parseFastPath("home"))
        assertEquals(VoiceIntent.Home, parseFastPath("go to the home screen"))
    }

    @Test
    fun `turn off works now or after a delay given in words or digits`() {
        assertEquals(VoiceIntent.PowerOff(), parseFastPath("turn off"))
        assertEquals(VoiceIntent.PowerOff(), parseFastPath("turn off the tv"))
        assertEquals(VoiceIntent.PowerOff(afterMinutes = 40), parseFastPath("turn off in forty minutes"))
        assertEquals(VoiceIntent.PowerOff(afterMinutes = 40), parseFastPath("turn off in 40 minutes"))
        assertEquals(VoiceIntent.PowerOff(afterMinutes = 120), parseFastPath("turn off the tv in two hours"))
        assertEquals(VoiceIntent.PowerOff(afterMinutes = 30), parseFastPath("turn off in half an hour"))
        assertEquals(VoiceIntent.PowerOff(afterMinutes = 90), parseFastPath("turn off in 1 hour and 30 minutes"))
    }

    @Test
    fun `a delay the sleep timer cannot hold is left to the assistant`() {
        assertNull(parseFastPath("turn off in thirty seconds"))
        assertNull(parseFastPath("turn off in three hundred hours"))
    }

    @Test
    fun `seeking back and ahead carries the spoken amount`() {
        assertEquals(VoiceIntent.SeekBy(-30_000), parseFastPath("go back thirty seconds"))
        assertEquals(VoiceIntent.SeekBy(120_000), parseFastPath("skip ahead 2 minutes"))
        assertEquals(VoiceIntent.SeekBy(-10_000), parseFastPath("rewind 10 seconds"))
        assertEquals(VoiceIntent.SeekBy(90_000), parseFastPath("fast forward 1 minute 30 seconds"))
    }

    @Test
    fun `next and previous are understood`() {
        assertEquals(VoiceIntent.Next, parseFastPath("next"))
        assertEquals(VoiceIntent.Next, parseFastPath("next episode"))
        assertEquals(VoiceIntent.Previous, parseFastPath("previous"))
        assertEquals(VoiceIntent.Previous, parseFastPath("previous song"))
    }

    @Test
    fun `scrolling names its direction`() {
        assertEquals(VoiceIntent.Scroll(Direction.DOWN), parseFastPath("scroll down"))
        assertEquals(VoiceIntent.Scroll(Direction.UP), parseFastPath("scroll up"))
    }

    @Test
    fun `choosing by position counts from one`() {
        assertEquals(VoiceIntent.SelectItem(2), parseFastPath("select the second one"))
        assertEquals(VoiceIntent.SelectItem(1), parseFastPath("open the first result"))
        assertEquals(VoiceIntent.SelectItem(3), parseFastPath("pick number three"))
        assertEquals(VoiceIntent.SelectItem(4), parseFastPath("the 4th one"))
    }

    @Test
    fun `search carries the query and the app when one is named`() {
        assertEquals(VoiceIntent.Search("lo-fi beats"), parseFastPath("search for lo-fi beats"))
        assertEquals(VoiceIntent.Search("lo-fi beats", app = "YouTube"), parseFastPath("Search for lo-fi beats on YouTube"))
        assertEquals(VoiceIntent.Search("Tom and Jerry"), parseFastPath("search Tom and Jerry"))
    }

    @Test
    fun `with the installed apps known, on only splits off a real app`() {
        val apps = listOf("YouTube", "Netflix")
        assertEquals(VoiceIntent.Search("man on fire"), parseFastPath("search for man on fire", apps))
        assertEquals(VoiceIntent.Search("man on fire", app = "netflix"), parseFastPath("search for man on fire on netflix", apps))
    }

    @Test
    fun `common romanised hindi commands are understood`() {
        assertEquals(VoiceIntent.VolumeStep(up = true), parseFastPath("awaaz badhao"))
        assertEquals(VoiceIntent.VolumeStep(up = false), parseFastPath("awaaz kam karo"))
        assertEquals(VoiceIntent.PowerOff(), parseFastPath("band karo"))
        assertEquals(VoiceIntent.PowerOff(), parseFastPath("TV band kar do"))
        assertEquals(VoiceIntent.Mute(true), parseFastPath("awaaz band karo"))
        assertEquals(VoiceIntent.Play, parseFastPath("chalao"))
        assertEquals(VoiceIntent.Pause, parseFastPath("roko"))
        assertEquals(VoiceIntent.OpenApp("Hotstar"), parseFastPath("Hotstar chalao"))
        assertEquals(VoiceIntent.OpenApp("YouTube"), parseFastPath("YouTube kholo"))
        assertEquals(VoiceIntent.Back, parseFastPath("wapas jao"))
    }

    @Test
    fun `case punctuation and politeness do not matter`() {
        assertEquals(VoiceIntent.Pause, parseFastPath("Please pause."))
        assertEquals(VoiceIntent.VolumeStep(up = true), parseFastPath("Can you turn the volume up?"))
        assertEquals(VoiceIntent.PowerOff(afterMinutes = 40), parseFastPath("  Turn off in Forty Minutes, please "))
    }

    @Test
    fun `anything else is not a fast-path command`() {
        val requests = listOf(
            "",
            "what's the weather tomorrow",
            "play the next episode of Panchayat",
            "find yesterday's match highlights and play them",
            "pause the movie when the doorbell rings",
            "open netflix and play stranger things",
            "who is this actor",
            "voices are too quiet",
            "movie mode",
            "volume",
        )
        for (request in requests) assertNull(request, parseFastPath(request))
    }

    @Test
    fun `intents map to the remote command that does exactly the same`() {
        assertEquals(Command.Key(RemoteKey.VOLUME_UP), VoiceIntent.VolumeStep(up = true).toCommand())
        assertEquals(Command.Key(RemoteKey.VOLUME_DOWN), VoiceIntent.VolumeStep(up = false).toCommand())
        assertEquals(Command.Key(RemoteKey.BACK), VoiceIntent.Back.toCommand())
        assertEquals(Command.Key(RemoteKey.HOME), VoiceIntent.Home.toCommand())
        assertEquals(Command.Key(RemoteKey.NEXT), VoiceIntent.Next.toCommand())
        assertEquals(Command.Key(RemoteKey.PREVIOUS), VoiceIntent.Previous.toCommand())
        assertEquals(Command.SeekBy(-30_000), VoiceIntent.SeekBy(-30_000).toCommand())
        assertEquals(Command.Power(PowerAction.STANDBY), VoiceIntent.PowerOff().toCommand())
    }

    @Test
    fun `intents a toggle or a single key cannot express have no command`() {
        assertNull(VoiceIntent.Pause.toCommand())
        assertNull(VoiceIntent.Mute(true).toCommand())
        assertNull(VoiceIntent.SetVolume(30).toCommand())
        assertNull(VoiceIntent.PowerOff(afterMinutes = 40).toCommand())
        assertNull(VoiceIntent.OpenApp("Hotstar").toCommand())
    }

    @Test
    fun `number words read as numbers`() {
        assertEquals(40, parseNumber("forty"))
        assertEquals(45, parseNumber("forty five"))
        assertEquals(100, parseNumber("one hundred"))
        assertEquals(7, parseNumber("7"))
        assertNull(parseNumber("several"))
    }

    @Test
    fun `night mode switches on and off without the assistant`() {
        for (on in listOf("night mode on", "turn on night mode", "switch night mode on", "enable night mode")) {
            assertEquals(on, VoiceIntent.NightMode(true), parseFastPath(on))
        }
        for (off in listOf("night mode off", "turn off night mode", "turn night mode off", "disable night mode")) {
            assertEquals(off, VoiceIntent.NightMode(false), parseFastPath(off))
        }
        assertEquals(null, parseFastPath("what is night mode"))
    }
}
