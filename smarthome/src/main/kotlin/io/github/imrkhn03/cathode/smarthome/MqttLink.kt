package io.github.imrkhn03.cathode.smarthome

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.URI
import java.net.URISyntaxException

enum class MqttConnectionState { DISCONNECTED, CONNECTING, CONNECTED }

/**
 * [retained] on an incoming message means the broker replayed a stored one on subscribe. On an outgoing
 * message it asks the broker to store it.
 */
data class MqttMessage(val topic: String, val payload: String, val retained: Boolean = false)

data class MqttWill(val topic: String, val payload: String, val retained: Boolean = true)

data class MqttSession(
    val brokerUrl: String,
    val clientId: String,
    val username: String? = null,
    val password: Secret? = null,
    val will: MqttWill? = null,
)

class MqttLinkException(message: String, cause: Throwable? = null) : Exception(message, cause)

interface MqttLink {
    val state: StateFlow<MqttConnectionState>
    val messages: SharedFlow<MqttMessage>

    /** Replaces any earlier session. Throws [MqttLinkException] when the broker cannot be reached or refuses. */
    suspend fun connect(session: MqttSession)

    suspend fun publish(topic: String, payload: String, retain: Boolean = false)

    /** Subscriptions do not survive a reconnect. Subscribe again whenever [state] returns to CONNECTED. */
    suspend fun subscribe(topicFilter: String)

    suspend fun disconnect()
}

private val BROKER_SCHEMES = mapOf(
    "mqtt" to "tcp",
    "tcp" to "tcp",
    "mqtts" to "ssl",
    "ssl" to "ssl",
    "tls" to "ssl",
    "ws" to "ws",
    "wss" to "wss",
)

private val BROKER_PORTS = mapOf("tcp" to 1883, "ssl" to 8883, "ws" to 80, "wss" to 443)

/**
 * The address in the form the MQTT client accepts, or null when it is not a broker address. Credentials in
 * the address are refused because an address is shown and logged where a password must not be.
 */
fun normalizeBrokerUrl(raw: String): String? {
    val text = raw.trim()
    val uri = try {
        URI(if ("://" in text) text else "tcp://$text")
    } catch (e: URISyntaxException) {
        return null
    }
    val scheme = BROKER_SCHEMES[uri.scheme?.lowercase()] ?: return null
    val host = uri.host ?: return null
    if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
    val path = uri.rawPath.orEmpty().trimEnd('/')
    if (path.isNotEmpty() && !scheme.startsWith("ws")) return null
    val port = if (uri.port == -1) BROKER_PORTS.getValue(scheme) else uri.port
    return "$scheme://$host:$port$path"
}
