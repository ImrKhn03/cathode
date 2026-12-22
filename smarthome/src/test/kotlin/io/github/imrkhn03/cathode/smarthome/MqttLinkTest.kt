package io.github.imrkhn03.cathode.smarthome

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MqttLinkTest {
    @Test
    fun `a bare host gets the plain mqtt scheme and port`() {
        assertEquals("tcp://192.168.1.10:1883", normalizeBrokerUrl("192.168.1.10"))
        assertEquals("tcp://broker.local:1884", normalizeBrokerUrl(" broker.local:1884 "))
    }

    @Test
    fun `mqtt schemes are turned into the ones the client knows`() {
        assertEquals("tcp://broker.local:1883", normalizeBrokerUrl("mqtt://broker.local"))
        assertEquals("ssl://broker.local:8883", normalizeBrokerUrl("mqtts://broker.local"))
        assertEquals("ssl://broker.local:8884", normalizeBrokerUrl("SSL://broker.local:8884/"))
        assertEquals("wss://broker.local:443/mqtt", normalizeBrokerUrl("wss://broker.local/mqtt"))
    }

    @Test
    fun `addresses that are not brokers are refused`() {
        assertNull(normalizeBrokerUrl(""))
        assertNull(normalizeBrokerUrl("http://broker.local"))
        assertNull(normalizeBrokerUrl("tcp://broker.local/some/path"))
        assertNull(normalizeBrokerUrl("broker local"))
    }

    @Test
    fun `an address carrying credentials is refused so a password never sits in a url`() {
        assertNull(normalizeBrokerUrl("mqtt://user:hunter2@broker.local"))
    }

    @Test
    fun `the session's credentials and last will reach the mqtt client`() {
        val options = pahoOptions(
            MqttSession(
                brokerUrl = "tcp://broker.local:1883",
                clientId = "cathode_stick-1",
                username = "tv",
                password = Secret("hunter2"),
                will = MqttWill("cathode/cathode_stick-1/availability", "offline", retained = true),
            ),
        )
        assertEquals("tv", options.userName)
        assertArrayEquals("hunter2".toCharArray(), options.password)
        assertEquals("cathode/cathode_stick-1/availability", options.willDestination)
        assertEquals("offline", String(options.willMessage.payload))
        assertTrue(options.willMessage.isRetained)
        assertTrue(options.isAutomaticReconnect)
    }

    @Test
    fun `a session without a will or credentials sets none`() {
        val options = pahoOptions(MqttSession("tcp://broker.local:1883", "cathode_stick-1"))
        assertNull(options.userName)
        assertNull(options.password)
        assertNull(options.willMessage)
    }

    @Test
    fun `a secret never prints its value`() {
        val session = MqttSession("tcp://broker.local:1883", "cathode", "tv", Secret("hunter2"))
        assertFalse(session.toString().contains("hunter2"))
        assertFalse("${Secret("hunter2")}".contains("hunter2"))
    }

    @Test
    fun `a link that was never connected refuses to publish`() {
        val link = PahoMqttLink()
        assertEquals(MqttConnectionState.DISCONNECTED, link.state.value)
        val failure = runCatching { kotlinx.coroutines.runBlocking { link.publish("a/b", "c") } }.exceptionOrNull()
        assertTrue(failure is MqttLinkException)
    }
}
