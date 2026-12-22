package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.StickMode
import io.github.imrkhn03.cathode.protocol.StickStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.CopyOnWriteArrayList

class FakeMqttLink : MqttLink {
    override val state = MutableStateFlow(MqttConnectionState.DISCONNECTED)
    override val messages = MutableSharedFlow<MqttMessage>(extraBufferCapacity = 64)

    val published = CopyOnWriteArrayList<MqttMessage>()
    val subscriptions = CopyOnWriteArrayList<String>()
    val sessions = CopyOnWriteArrayList<MqttSession>()
    var refusals = 0
    var disconnects = 0

    override suspend fun connect(session: MqttSession) {
        if (refusals > 0) {
            refusals--
            throw MqttLinkException("The broker refused")
        }
        sessions += session
        state.value = MqttConnectionState.CONNECTED
    }

    override suspend fun publish(topic: String, payload: String, retain: Boolean) {
        requireConnected()
        published += MqttMessage(topic, payload, retain)
    }

    override suspend fun subscribe(topicFilter: String) {
        requireConnected()
        subscriptions += topicFilter
    }

    override suspend fun disconnect() {
        disconnects++
        subscriptions.clear()
        state.value = MqttConnectionState.DISCONNECTED
    }

    fun drop() {
        subscriptions.clear()
        state.value = MqttConnectionState.CONNECTING
    }

    fun restore() {
        state.value = MqttConnectionState.CONNECTED
    }

    suspend fun deliver(topic: String, payload: String, retained: Boolean = false) {
        messages.emit(MqttMessage(topic, payload, retained))
    }

    /** What a broker would hold: the last retained payload per topic, with an empty payload clearing it. */
    fun retainedOnBroker(): Map<String, String> =
        published.filter { it.retained }.fold(emptyMap()) { held, message ->
            if (message.payload.isEmpty()) held - message.topic else held + (message.topic to message.payload)
        }

    fun payloadsOn(topic: String): List<String> = published.filter { it.topic == topic }.map { it.payload }

    private fun requireConnected() {
        if (state.value != MqttConnectionState.CONNECTED) throw MqttLinkException("Not connected")
    }
}

class MemoryBlobs(private var bytes: ByteArray? = null) : BlobStore {
    override fun read(): ByteArray? = bytes
    override fun write(bytes: ByteArray) {
        this.bytes = bytes
    }

    fun text(): String = bytes?.decodeToString().orEmpty()
}

class RecordingSink : CommandSink {
    val commands = CopyOnWriteArrayList<Command>()
    override suspend fun send(command: Command) {
        commands += command
    }
}

class RecordingUdp : UdpSender {
    data class Datagram(val host: String, val port: Int, val payload: ByteArray)

    val sent = CopyOnWriteArrayList<Datagram>()
    override suspend fun send(host: String, port: Int, payload: ByteArray): Boolean {
        sent += Datagram(host, port, payload)
        return true
    }
}

fun stickStatus(
    volume: Int = 7,
    currentApp: String? = "com.netflix.mediaclient",
    mode: StickMode = StickMode.TV,
    screenOn: Boolean = true,
    batteryCelsius: Float? = 31.5f,
) = StickStatus(
    id = "stick-1",
    name = "Living room",
    mode = mode,
    screenOn = screenOn,
    volume = volume,
    volumeMax = 15,
    muted = false,
    currentApp = currentApp,
    batteryCelsius = batteryCelsius,
    role = "OWNER",
)

fun playing(title: String? = "Dune", playing: Boolean = true) =
    NowPlaying(app = "com.netflix.mediaclient", title = title, playing = playing)

val NETFLIX = HaApp("com.netflix.mediaclient", "Netflix")
val SPOTIFY = HaApp("com.spotify.music", "Spotify")

fun solidFrame(width: Int, height: Int, argb: Int): Frame = Frame(IntArray(width * height) { argb }, width, height)
