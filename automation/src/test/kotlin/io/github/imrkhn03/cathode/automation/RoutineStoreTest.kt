package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.PowerAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutineStoreTest {
    private val lights = Routine("Lights", actions = listOf(RoutineAction.Scene("Evening")))

    @Test
    fun `a new TV starts with good night, movie night and the weekly reboot`() {
        val store = RoutineStore(MemoryStore())
        assertEquals(listOf("Good night", "Movie night", "Weekly reboot"), store.routines.value.map { it.name })
    }

    @Test
    fun `good night fades, pauses and ends in standby`() {
        val goodNight = builtInRoutines().first { it.name == GOOD_NIGHT }
        assertTrue(goodNight.actions.first() is RoutineAction.FadeOut)
        assertTrue(RoutineAction.Pause in goodNight.actions)
        assertEquals(RoutineAction.Send(Command.Power(PowerAction.STANDBY)), goodNight.actions.last())
        assertEquals(listOf(Trigger.Phrase("Good night")), goodNight.triggers)
    }

    @Test
    fun `movie night sets the scene and launches the chosen app`() {
        val movieNight = builtInRoutines(movieApp = "in.startv.hotstar").first { it.name == MOVIE_NIGHT }
        assertEquals(listOf(RoutineAction.Scene("Movie night"), RoutineAction.LaunchApp("in.startv.hotstar")), movieNight.actions)
    }

    @Test
    fun `the weekly reboot is once a week in the early hours and leaves a film alone`() {
        val reboot = builtInRoutines().first { it.name == WEEKLY_REBOOT }
        val time = reboot.triggers.single() as Trigger.At
        assertEquals(1, time.days.size)
        assertTrue(time.hour in 2..5)
        assertEquals(listOf(Condition.Playing(false)), reboot.conditions)
        assertEquals(listOf(RoutineAction.Reboot), reboot.actions)
    }

    @Test
    fun `every built-in routine passes its own validation`() {
        builtInRoutines().forEach { assertEquals(it, it.validated()) }
    }

    @Test
    fun `routines survive a restart`() {
        val disk = MemoryStore()
        RoutineStore(disk).save(lights)
        assertEquals(lights, RoutineStore(disk).find("Lights"))
    }

    @Test
    fun `an edited built-in keeps the edit after a restart`() {
        val disk = MemoryStore()
        val store = RoutineStore(disk)
        val edited = store.find(GOOD_NIGHT)!!.copy(actions = listOf(RoutineAction.Pause))
        store.save(edited)
        assertEquals(edited, RoutineStore(disk).find(GOOD_NIGHT))
        assertEquals(3, RoutineStore(disk).routines.value.size)
    }

    @Test
    fun `a deleted built-in stays deleted`() {
        val disk = MemoryStore()
        assertTrue(RoutineStore(disk).delete(WEEKLY_REBOOT))
        assertNull(RoutineStore(disk).find(WEEKLY_REBOOT))
    }

    @Test
    fun `saving under an existing name replaces that routine whatever the case`() {
        val store = RoutineStore(MemoryStore(), defaults = listOf(lights))
        val changed = Routine("lights", actions = listOf(RoutineAction.Scene("Dim")))
        store.save(changed)
        assertEquals(listOf(changed), store.routines.value)
    }

    @Test
    fun `deleting a routine that is not there says so`() {
        assertFalse(RoutineStore(MemoryStore()).delete("Nope"))
    }

    @Test
    fun `stored bytes that are not routines bring the built-ins back`() {
        val store = RoutineStore(MemoryStore("not json at all {".encodeToByteArray()))
        assertEquals(3, store.routines.value.size)
    }

    @Test
    fun `one stored routine that no longer makes sense does not lose the others`() {
        val stored = """
            [
              {"name":"Lights","actions":[{"t":"scene","name":"Evening"}]},
              {"name":"Broken","triggers":[{"t":"time","hour":25}],"actions":[{"t":"pause"}]},
              {"name":"From the future","actions":[{"t":"teleport"}]}
            ]
        """.trimIndent()
        val store = RoutineStore(MemoryStore(stored.encodeToByteArray()))
        assertEquals(listOf(lights), store.routines.value)
    }

    @Test
    fun `a command inside a routine is stored the way it travels on the wire`() {
        val disk = MemoryStore()
        RoutineStore(disk, defaults = emptyList()).save(Routine("Off", actions = listOf(RoutineAction.Send(Command.Power(PowerAction.STANDBY)))))
        assertTrue(disk.read()!!.decodeToString().contains("""{"t":"command","command":{"t":"power","action":"STANDBY"}}"""))
    }

    @Test
    fun `a routine answers to its phrase however it is said`() {
        val store = RoutineStore(MemoryStore())
        assertEquals(GOOD_NIGHT, store.byPhrase("  good   NIGHT! ")?.name)
        assertNull(store.byPhrase("good morning"))
    }

    @Test
    fun `a routine that is switched off does not answer to its phrase`() {
        val store = RoutineStore(MemoryStore())
        store.save(store.find(GOOD_NIGHT)!!.copy(enabled = false))
        assertNull(store.byPhrase("good night"))
    }

    @Test
    fun `routines that cannot work are refused with the reason`() {
        val refused = mapOf(
            lights.copy(name = "  ") to "A routine needs a name",
            lights.copy(actions = emptyList()) to "A routine needs at least one action",
            lights.copy(triggers = listOf(Trigger.At(24))) to "A time of day runs from 00:00 to 23:59",
            lights.copy(triggers = listOf(Trigger.At(7, 60))) to "A time of day runs from 00:00 to 23:59",
            lights.copy(triggers = listOf(Trigger.At(7, days = emptySet()))) to "A timed trigger needs at least one day",
            lights.copy(triggers = listOf(Trigger.At(7, zone = "Mars/Olympus"))) to "There is no time zone named Mars/Olympus",
            lights.copy(triggers = listOf(Trigger.Idle(0))) to "Idle time must be between 1 and 1440 minutes",
            lights.copy(conditions = listOf(Condition.Between(8, 0, 8, 0))) to "A time window cannot start and end at the same minute",
            lights.copy(actions = listOf(RoutineAction.Wait(0))) to "A wait lasts between 1 and 3600 seconds",
            lights.copy(actions = listOf(RoutineAction.SetVolume(-1))) to "Volume must be between 0 and 100",
            lights.copy(actions = listOf(RoutineAction.Send(Command.GetStatus))) to "A routine cannot send a command that only reads",
            lights.copy(actions = listOf(RoutineAction.RunRoutine("lights"))) to "A routine cannot run itself",
        )
        val store = RoutineStore(MemoryStore(), defaults = emptyList())
        for ((routine, reason) in refused) {
            val thrown = assertThrows(InvalidRoutineException::class.java) { store.save(routine) }
            assertEquals(reason, thrown.message)
        }
        assertTrue(store.routines.value.isEmpty())
    }

    @Test
    fun `a saved name loses the spaces around it`() {
        assertEquals("Lights", RoutineStore(MemoryStore()).save(lights.copy(name = " Lights ")).name)
    }
}
