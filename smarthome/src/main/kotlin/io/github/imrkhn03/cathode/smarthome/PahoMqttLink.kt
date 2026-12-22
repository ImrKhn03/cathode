package io.github.imrkhn03.cathode.smarthome

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttException
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.eclipse.paho.client.mqttv3.MqttMessage as PahoMessage

private const val QOS = 1
private const val CONNECT_TIMEOUT_S = 10
private const val KEEP_ALIVE_S = 30
private const val MAX_INFLIGHT = 100
private const val QUIESCE_MS = 500L
private const val DISCONNECT_WAIT_MS = 1_000L
private const val INBOX_SIZE = 64

internal fun pahoOptions(session: MqttSession): MqttConnectOptions = MqttConnectOptions().apply {
    isCleanSession = true
    isAutomaticReconnect = true
    connectionTimeout = CONNECT_TIMEOUT_S
    keepAliveInterval = KEEP_ALIVE_S
    maxInflight = MAX_INFLIGHT
    session.username?.let { userName = it }
    session.password?.let { password = it.value.toCharArray() }
    session.will?.let { setWill(it.topic, it.payload.toByteArray(), QOS, it.retained) }
}

class PahoMqttLink : MqttLink {
    private val gate = Mutex()
    private val connection = MutableStateFlow(MqttConnectionState.DISCONNECTED)
    private val inbox = MutableSharedFlow<MqttMessage>(
        extraBufferCapacity = INBOX_SIZE,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    @Volatile
    private var client: MqttAsyncClient? = null

    override val state: StateFlow<MqttConnectionState> = connection.asStateFlow()
    override val messages: SharedFlow<MqttMessage> = inbox.asSharedFlow()

    override suspend fun connect(session: MqttSession) = gate.withLock {
        close()
        val next = try {
            MqttAsyncClient(session.brokerUrl, session.clientId, MemoryPersistence())
        } catch (e: IllegalArgumentException) {
            throw MqttLinkException("Not a broker address", e)
        } catch (e: MqttException) {
            throw MqttLinkException("The MQTT client could not start", e)
        }
        next.setCallback(Listener(next))
        client = next
        connection.value = MqttConnectionState.CONNECTING
        try {
            await { next.connect(pahoOptions(session), null, it) }
        } catch (e: Throwable) {
            close()
            throw e
        }
        connection.value = MqttConnectionState.CONNECTED
    }

    override suspend fun publish(topic: String, payload: String, retain: Boolean) {
        val current = connected()
        await { current.publish(topic, payload.toByteArray(), QOS, retain, null, it) }
    }

    override suspend fun subscribe(topicFilter: String) {
        val current = connected()
        await { current.subscribe(topicFilter, QOS, null, it) }
    }

    override suspend fun disconnect() = gate.withLock { close() }

    private fun connected(): MqttAsyncClient = client ?: throw MqttLinkException("Not connected to a broker")

    private suspend fun close() {
        val old = client ?: return
        client = null
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                old.disconnectForcibly(QUIESCE_MS, DISCONNECT_WAIT_MS)
                old.close(true)
            } catch (e: MqttException) {
                // A client that will not close is abandoned: its callbacks are ignored once it is replaced.
            }
        }
        connection.value = MqttConnectionState.DISCONNECTED
    }

    private suspend fun await(start: (IMqttActionListener) -> Unit) {
        suspendCancellableCoroutine { continuation ->
            val listener = object : IMqttActionListener {
                override fun onSuccess(token: IMqttToken?) {
                    continuation.resume(Unit)
                }

                override fun onFailure(token: IMqttToken?, cause: Throwable?) {
                    continuation.resumeWithException(MqttLinkException(cause?.message ?: REQUEST_FAILED, cause))
                }
            }
            try {
                start(listener)
            } catch (e: MqttException) {
                continuation.resumeWithException(MqttLinkException(e.message ?: REQUEST_FAILED, e))
            } catch (e: IllegalArgumentException) {
                continuation.resumeWithException(MqttLinkException("Not a valid topic", e))
            }
        }
    }

    private inner class Listener(private val source: MqttAsyncClient) : MqttCallbackExtended {
        override fun connectComplete(reconnect: Boolean, serverURI: String?) {
            if (client === source) connection.value = MqttConnectionState.CONNECTED
        }

        override fun connectionLost(cause: Throwable?) {
            if (client === source) connection.value = MqttConnectionState.CONNECTING
        }

        override fun messageArrived(topic: String, message: PahoMessage) {
            if (client !== source) return
            inbox.tryEmit(MqttMessage(topic, String(message.payload, Charsets.UTF_8), message.isRetained))
        }

        override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
    }

    private companion object {
        const val REQUEST_FAILED = "The MQTT request failed"
    }
}
