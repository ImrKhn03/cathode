package io.github.imrkhn03.cathode.pairing

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessTest {
    private fun allowed(role: DeviceRole, command: Command) = role.allows(checkNotNull(command.permission()))

    @Test
    fun `a guest can navigate, control playback and read status`() {
        assertTrue(allowed(DeviceRole.GUEST, Command.Key(RemoteKey.DPAD_UP)))
        assertTrue(allowed(DeviceRole.GUEST, Command.Key(RemoteKey.PLAY_PAUSE)))
        assertTrue(allowed(DeviceRole.GUEST, Command.Key(RemoteKey.VOLUME_DOWN)))
        assertTrue(allowed(DeviceRole.GUEST, Command.GetStatus))
        assertTrue(allowed(DeviceRole.GUEST, Command.ListApps))
    }

    @Test
    fun `a guest cannot type, launch apps or switch the TV off`() {
        assertFalse(allowed(DeviceRole.GUEST, Command.Text("x")))
        assertFalse(allowed(DeviceRole.GUEST, Command.Edit(EditAction.ENTER)))
        assertFalse(allowed(DeviceRole.GUEST, Command.Launch("com.android.settings")))
        assertFalse(allowed(DeviceRole.GUEST, Command.Power(PowerAction.STANDBY)))
    }

    @Test
    fun `household and owner can do all of it`() {
        val commands = listOf(
            Command.Key(RemoteKey.HOME),
            Command.Text("x"),
            Command.Launch("com.netflix.mediaclient"),
            Command.Power(PowerAction.TOGGLE),
        )
        for (role in listOf(DeviceRole.OWNER, DeviceRole.HOUSEHOLD)) {
            assertTrue(commands.all { allowed(role, it) })
        }
    }

    @Test
    fun `the gate admits one pairing at a time`() {
        val gate = PairingGate { 0 }
        assertNull(gate.enter())
        assertEquals(LinkFailure.PAIRING_BUSY, gate.enter())
        gate.leave(paired = true)
        assertNull(gate.enter())
    }

    @Test
    fun `a success clears earlier failures`() {
        val gate = PairingGate { 0 }
        repeat(PairingGate.MAX_FAILURES - 1) {
            assertNull(gate.enter())
            gate.leave(paired = false)
        }
        assertNull(gate.enter())
        gate.leave(paired = true)
        repeat(PairingGate.MAX_FAILURES - 1) {
            assertNull(gate.enter())
            gate.leave(paired = false)
        }
        assertNull(gate.enter())
    }

    @Test
    fun `the lockout ends on its own`() {
        var now = 0L
        val gate = PairingGate { now }
        repeat(PairingGate.MAX_FAILURES) {
            gate.enter()
            gate.leave(paired = false)
        }
        assertEquals(LinkFailure.PAIRING_LOCKED, gate.enter())
        now = PairingGate.LOCKOUT_MS - 1
        assertEquals(LinkFailure.PAIRING_LOCKED, gate.enter())
        now = PairingGate.LOCKOUT_MS
        assertNull(gate.enter())
    }

    private fun emptyRegistry() = DeviceRegistry(object : BlobStore {
        var bytes: ByteArray? = null
        override fun read() = bytes
        override fun write(bytes: ByteArray) {
            this.bytes = bytes
        }
    })

    @Test
    fun `a phone that pairs again takes the place of its earlier entry and keeps its role`() {
        val registry = emptyRegistry()
        registry.add("Owner", ByteArray(32) { 1 }, 0, tag = "phone-a")
        val tablet = registry.add("Tablet", ByteArray(32) { 2 }, 0, tag = "tablet-b")
        registry.setRole(tablet.id, DeviceRole.GUEST)

        val again = registry.add("Tablet", ByteArray(32) { 3 }, 5, tag = "tablet-b")

        assertEquals(listOf("Owner", "Tablet"), registry.devices.value.map { it.name })
        assertEquals(null, registry.find(tablet.id))
        assertEquals(DeviceRole.GUEST, registry.find(again.id)?.role)
    }

    @Test
    fun `the owner's phone is still the owner after pairing again`() {
        val registry = emptyRegistry()
        registry.add("Phone", ByteArray(32) { 1 }, 0, tag = "phone-a")
        registry.add("Tablet", ByteArray(32) { 2 }, 0, tag = "tablet-b")

        val again = registry.add("Phone", ByteArray(32) { 3 }, 5, tag = "phone-a")

        assertEquals(2, registry.devices.value.size)
        assertEquals(DeviceRole.OWNER, registry.find(again.id)?.role)
    }

    @Test
    fun `two phones of the same model stay two remotes`() {
        val registry = emptyRegistry()
        registry.add("Nothing Phone (3)", ByteArray(32) { 1 }, 0, tag = "phone-a")
        registry.add("Nothing Phone (3)", ByteArray(32) { 2 }, 0, tag = "phone-b")
        assertEquals(2, registry.devices.value.size)
    }

    @Test
    fun `remotes that send no tag never replace one another`() {
        val registry = emptyRegistry()
        registry.add("Old remote", ByteArray(32) { 1 }, 0)
        registry.add("Old remote", ByteArray(32) { 2 }, 0)
        assertEquals(2, registry.devices.value.size)
    }

    @Test
    fun `changing a role is remembered`() {
        val registry = DeviceRegistry(object : BlobStore {
            var bytes: ByteArray? = null
            override fun read() = bytes
            override fun write(bytes: ByteArray) {
                this.bytes = bytes
            }
        })
        val owner = registry.add("Owner", ByteArray(32) { 1 }, 0)
        val other = registry.add("Other", ByteArray(32) { 2 }, 0)
        registry.setRole(other.id, DeviceRole.GUEST)
        assertEquals(DeviceRole.OWNER, registry.find(owner.id)?.role)
        assertEquals(DeviceRole.GUEST, registry.find(other.id)?.role)
    }
}
