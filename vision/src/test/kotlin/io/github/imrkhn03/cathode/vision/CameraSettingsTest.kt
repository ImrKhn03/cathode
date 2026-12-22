package io.github.imrkhn03.cathode.vision

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import io.github.imrkhn03.cathode.vision.CameraSettings.Companion.patched
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraSettingsTest {
    private fun patch(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `every camera feature starts switched off`() {
        assertFalse(CameraSettings().anyOn)
    }

    @Test
    fun `a patch changes only the fields it names, nested ones included`() {
        val next = CameraSettings().patched(patch("""{"gestures": true, "rules": {"standbyAfterEmptyMinutes": 45}}"""))
        assertTrue(next.gestures)
        assertFalse(next.presence)
        assertEquals(45, next.rules.standbyAfterEmptyMinutes)
        assertTrue("an unnamed rule keeps its value", next.rules.pauseWhenAway)
    }

    @Test
    fun `a wrong value is refused with a reason`() {
        assertThrows(IllegalArgumentException::class.java) { CameraSettings().patched(patch("""{"gestures": "yes please"}""")) }
        assertThrows(IllegalArgumentException::class.java) { CameraSettings().patched(patch("""{"rules": {"standbyAfterEmptyMinutes": 9999}}""")) }
        assertThrows(IllegalArgumentException::class.java) { CameraSettings().patched(patch("""{"facing": "SIDEWAYS"}""")) }
    }

    @Test
    fun `settings survive a save and damaged ones read as the defaults`() {
        val saved = CameraSettings(presence = true, facing = CameraFacing.BACK)
        assertEquals(saved, CameraSettings.decode(saved.encode()))
        assertEquals(CameraSettings(), CameraSettings.decode("not json".encodeToByteArray()))
        assertEquals(CameraSettings(), CameraSettings.decode(null))
    }

    @Test
    fun `cursor speed runs from half to double, with the middle setting unchanged`() {
        assertEquals(1f, CameraSettings().cursorSpeedFactor, 0f)
        assertEquals(0.5f, CameraSettings(cursorSpeed = 1).cursorSpeedFactor, 0f)
        assertEquals(2f, CameraSettings(cursorSpeed = 5).cursorSpeedFactor, 0f)
        val faster = with(CameraSettings) { CameraSettings().patched(JsonObject(mapOf("cursorSpeed" to JsonPrimitive(4)))) }
        assertEquals(4, faster.cursorSpeed)
        assertThrows(IllegalArgumentException::class.java) {
            with(CameraSettings) { CameraSettings().patched(JsonObject(mapOf("cursorSpeed" to JsonPrimitive(9)))) }
        }
    }

    @Test
    fun `switching pause-when-away on starts the room being watched, and off stops it unless something else needs it`() {
        val on = CameraSettings(rules = PresenceSettings(pauseWhenAway = false, resumeOnReturn = false, wakeOnEntry = false)).withAwayPause(true)
        assertTrue(on.presence && on.awayPause && on.rules.resumeOnReturn)
        val off = on.withAwayPause(false)
        assertFalse(off.awayPause)
        assertFalse("nothing else needs the room watched", off.presence)
        val stillWaking = CameraSettings(presence = true).withAwayPause(false)
        assertTrue("walking in still wakes the TV", stillWaking.presence && !stillWaking.awayPause)
    }
}
