package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.StickStatus
import io.ktor.client.HttpClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class HomeStatus(
    val mqtt: MqttConnectionState,
    val discovery: Boolean,
    val homeAssistant: Boolean,
    val bias: Boolean,
    val doorbell: DoorbellEvent?,
    val problem: String? = null,
)

private const val FIRST_RETRY_MS = 1_000L
private const val MAX_RETRY_MS = 60_000L
private const val ENTITY_POLL_MS = 2_000L
private const val SNAPSHOT_WAIT_MS = 3_000L
private const val MILLIS_PER_SECOND = 1_000L

/** Long enough that a skip to the next track, which pauses for a moment, does not flick the lights. */
private const val SETTLE_MS = 1_500L

/**
 * The smart-home side of the stick. Feed it the stick's state with the `on…` functions, keep [run] going
 * for as long as the stick is a TV, and show [doorbell] in the corner of the picture.
 */
class SmartHome(
    private val store: HomeSettingsStore,
    private val link: MqttLink,
    private val http: HttpClient,
    private val sink: CommandSink,
    private val udp: UdpSender,
    private val frames: FrameSource,
    stickId: String,
    clock: () -> Long = System::currentTimeMillis,
) {
    private val topics = HaTopics(haNodeId(stickId))
    private val bridge = HaBridge(link, sink, topics)
    private val bell = Doorbell(clock)
    private val status = MutableStateFlow<StickStatus?>(null)
    private val nowPlaying = MutableStateFlow<NowPlaying?>(null)
    private val apps = MutableStateFlow<List<HaApp>>(emptyList())
    private val artwork = MutableStateFlow<List<Rgb>>(emptyList())
    private val problem = MutableStateFlow<String?>(null)

    val doorbell: StateFlow<DoorbellEvent?> get() = bell.active
    val doorbellSignals: SharedFlow<DoorbellSignal> get() = bell.signals

    fun onStatus(status: StickStatus) {
        this.status.value = status
    }

    fun onNowPlaying(nowPlaying: NowPlaying?) {
        this.nowPlaying.value = nowPlaying
    }

    fun onApps(apps: List<AppEntry>) {
        this.apps.value = apps.map { HaApp(it.packageName, it.label) }
    }

    /** Colours from the current artwork, used when the screen grabber only sees black. */
    fun onArtworkColours(colours: List<Rgb>) {
        artwork.value = colours
    }

    fun status(): HomeStatus {
        val settings = store.settings.value
        return HomeStatus(
            mqtt = link.state.value,
            discovery = settings.mqtt.discovery,
            homeAssistant = clientFor(settings.homeAssistant) != null,
            bias = settings.bias.on,
            doorbell = bell.active.value,
            problem = problem.value,
        )
    }

    /** Throws [HomeAssistantException], as do the two below. */
    suspend fun scenes(): List<HaScene> = client().scenes()

    suspend fun activate(scene: EntityId) {
        client().activateScene(scene)
    }

    suspend fun devices(): List<HaControl> = client().devices()

    suspend fun switch(device: EntityId, on: Boolean) = client().switch(device, on)

    suspend fun level(device: EntityId, percent: Int) = client().level(device, percent)

    suspend fun activate(named: NamedScene) {
        named.scene?.let { activate(it) }
        named.commands.forEach { sink.send(it) }
    }

    fun dismissDoorbell(): Boolean = bell.dismiss()

    /** Runs until cancelled. */
    suspend fun run() = coroutineScope {
        launch { bell.autoDismiss() }
        launch {
            combine(status.filterNotNull(), nowPlaying, apps, ::HaView).collect(bridge::show)
        }
        launch { runMqtt() }
        launch { triggerScenes() }
        launch { watchDoorbellEntity() }
        launch { runBias() }
    }

    private fun clientFor(settings: HomeAssistantSettings): HomeAssistantClient? {
        val url = settings.url ?: return null
        val token = settings.token ?: return null
        return HomeAssistantClient(http, url, token)
    }

    private fun client(): HomeAssistantClient = clientFor(store.settings.value.homeAssistant)
        ?: throw HomeAssistantException(HaFailure.NOT_CONFIGURED, "Home Assistant is not set up")

    /**
     * For work nobody is waiting on, such as a scene that follows playback. A failure has no caller to go
     * to, so it shows in [status] until a later call works.
     */
    private suspend fun <T> unattended(call: suspend (HomeAssistantClient) -> T): T? = try {
        call(client()).also { problem.value = null }
    } catch (e: HomeAssistantException) {
        problem.value = e.message
        null
    }

    private data class MqttPlan(val mqtt: MqttSettings, val watchesTopic: Boolean) {
        val url: String? get() = mqtt.brokerUrl?.takeIf { mqtt.discovery || watchesTopic }
    }

    private suspend fun runMqtt() = coroutineScope {
        var live: MqttSettings? = null
        var session: Job? = null
        try {
            store.settings.map { MqttPlan(it.mqtt, it.doorbell.topic != null) }.distinctUntilChanged().collect { plan ->
                val url = plan.url
                session?.cancelAndJoin()
                live?.let { leave(it, keepEntities = plan.mqtt.discovery && url == it.brokerUrl) }
                live = plan.mqtt.takeIf { url != null }
                session = url?.let { launch { serve(plan.mqtt, it) } }
            }
        } finally {
            withContext(NonCancellable) {
                session?.cancelAndJoin()
                live?.let { leave(it, keepEntities = true) }
            }
        }
    }

    private suspend fun serve(mqtt: MqttSettings, url: String) = coroutineScope {
        val will = bridge.will.takeIf { mqtt.discovery }
        connect(MqttSession(url, topics.nodeId, mqtt.username, mqtt.password, will))
        if (mqtt.discovery) launch { bridge.run() }
        launch { watchDoorbellTopic() }
    }

    private suspend fun connect(session: MqttSession) {
        var waitMs = FIRST_RETRY_MS
        while (true) {
            try {
                link.connect(session)
                return
            } catch (e: MqttLinkException) {
                delay(waitMs)
                waitMs = (waitMs * 2).coerceAtMost(MAX_RETRY_MS)
            }
        }
    }

    private suspend fun leave(old: MqttSettings, keepEntities: Boolean) {
        if (old.discovery && link.state.value == MqttConnectionState.CONNECTED) sayGoodbye(keepEntities)
        link.disconnect()
    }

    /** False when the broker went away first, which leaves the last will to mark the stick offline. */
    private suspend fun sayGoodbye(keepEntities: Boolean): Boolean = try {
        if (keepEntities) bridge.goOffline() else bridge.remove()
        true
    } catch (e: MqttLinkException) {
        false
    }

    private suspend fun watchDoorbellTopic() {
        store.settings.map { it.doorbell.topic }.distinctUntilChanged().collectLatest { topic ->
            if (topic == null) return@collectLatest
            coroutineScope {
                launch {
                    link.state.collectLatest { if (it == MqttConnectionState.CONNECTED) subscribe(topic) }
                }
                link.messages.filter { it.topic == topic && !it.retained }.collect { message ->
                    val settings = store.settings.value.doorbell
                    if (isRing(message.payload, settings.ringPayload)) ring(settings)
                }
            }
        }
    }

    private suspend fun subscribe(topic: String) {
        while (true) {
            try {
                link.subscribe(topic)
                return
            } catch (e: MqttLinkException) {
                delay(FIRST_RETRY_MS)
            }
        }
    }

    private suspend fun watchDoorbellEntity() {
        store.settings.map { it.homeAssistant to it.doorbell.entity }.distinctUntilChanged().collectLatest { (server, entity) ->
            if (clientFor(server) == null || entity == null) return@collectLatest
            var previous: String? = null
            while (true) {
                val current = unattended { it.state(entity) }?.state
                if (current != null) {
                    val settings = store.settings.value.doorbell
                    if (isRingTransition(entity, previous, current, settings.ringPayload)) ring(settings)
                    previous = current
                }
                delay(ENTITY_POLL_MS)
            }
        }
    }

    private suspend fun ring(settings: DoorbellSettings) {
        bell.ring(settings) {
            val camera = settings.camera ?: return@ring null
            withTimeoutOrNull(SNAPSHOT_WAIT_MS) { unattended { it.cameraSnapshotUrl(camera) } }
        }
    }

    private suspend fun triggerScenes() = coroutineScope {
        var settled = phaseOf(nowPlaying.value)
        nowPlaying.map(::phaseOf).distinctUntilChanged().collectLatest { phase ->
            delay(SETTLE_MS)
            val event = mediaEvent(settled, phase)
            settled = phase
            val scene = event?.let(store.settings.value.scenes::sceneFor) ?: return@collectLatest
            launch { unattended { it.activateScene(scene) } }
        }
    }

    private suspend fun runBias() {
        store.settings.map { it.bias }.distinctUntilChanged().collectLatest { bias ->
            val host = bias.host
            if (!bias.on || host == null || bias.layout.ledCount == 0) return@collectLatest
            val lighting = BiasLighting(bias.layout, bias.smoothing, bias.maxBrightness)
            while (true) {
                val colours = lighting.render(frames.frame(), artwork.value)
                wledPackets(colours).forEach { udp.send(host, bias.port, it) }
                delay(MILLIS_PER_SECOND / bias.framesPerSecond)
            }
        }
    }
}
