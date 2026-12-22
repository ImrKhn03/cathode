package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.protocol.Command
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

fun interface CommandSink {
    suspend fun send(command: Command)
}

private const val REPUBLISH_WAIT_MS = 5_000L

/** Keeps Home Assistant's picture of the stick current over MQTT and turns its commands into protocol ones. */
class HaBridge(
    private val link: MqttLink,
    private val sink: CommandSink,
    private val topics: HaTopics,
) {
    private val view = MutableStateFlow<HaView?>(null)
    private val births = MutableStateFlow(0)

    /** Give this to the broker on connect so a stick that vanishes shows as unavailable. */
    val will: MqttWill = MqttWill(topics.availability, HA_OFFLINE, retained = true)

    fun show(view: HaView) {
        this.view.value = view
    }

    /** Runs until cancelled. Announces on every connection and again whenever Home Assistant restarts. */
    suspend fun run(): Nothing = coroutineScope {
        launch { link.messages.collect(::receive) }
        link.state.collectLatest { state ->
            while (state == MqttConnectionState.CONNECTED) {
                try {
                    serve()
                } catch (e: MqttLinkException) {
                    delay(REPUBLISH_WAIT_MS)
                }
            }
        }
    }

    suspend fun goOffline() {
        link.publish(topics.availability, HA_OFFLINE, retain = true)
    }

    suspend fun remove() {
        removalMessages(topics).forEach { link.publish(it.topic, it.payload, it.retained) }
    }

    private suspend fun serve() {
        link.subscribe(topics.commandFilter)
        link.subscribe(topics.birth)
        var announced: Pair<HaDevice, Int>? = null
        var sent = emptyMap<String, String>()
        combine(view.filterNotNull(), births) { current, birth -> current to birth }.collect { (current, birth) ->
            val announcement = current.device to birth
            if (announced != announcement) {
                discoveryMessages(topics, current.device).forEach { link.publish(it.topic, it.payload, it.retained) }
                link.publish(topics.availability, HA_ONLINE, retain = true)
                announced = announcement
                sent = emptyMap()
            }
            val states = stateMessages(topics, current).associate { it.topic to it.payload }
            states.filter { (topic, payload) -> sent[topic] != payload }
                .forEach { (topic, payload) -> link.publish(topic, payload, retain = true) }
            sent = states
        }
    }

    private suspend fun receive(message: MqttMessage) {
        if (message.topic == topics.birth) {
            if (message.payload == HA_ONLINE) births.update { it + 1 }
            return
        }
        val current = view.value ?: return
        commandsFor(topics, current, message).forEach { sink.send(it) }
    }
}
