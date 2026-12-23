package io.github.imrkhn03.cathode.stick

import io.github.imrkhn03.cathode.stick.input.FocusTracker
import io.github.imrkhn03.cathode.stick.listen.SoundCapture
import io.github.imrkhn03.cathode.stick.store.InstalledAdapters
import io.github.imrkhn03.cathode.stick.media.Pictures
import io.github.imrkhn03.cathode.stick.ambient.AmbientFeed
import io.github.imrkhn03.cathode.stick.ambient.AmbientController
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import io.github.imrkhn03.cathode.pairing.DeviceRegistry
import io.github.imrkhn03.cathode.pairing.PairingGate
import io.github.imrkhn03.cathode.pairing.PairingPrompt
import io.github.imrkhn03.cathode.pairing.StickLinkAcceptor
import io.github.imrkhn03.cathode.pairing.android.KeystoreBlobStore
import io.github.imrkhn03.cathode.stick.admin.DevicePolicy
import io.github.imrkhn03.cathode.stick.admin.SecureSettings
import io.github.imrkhn03.cathode.adapters.Catalogue
import io.github.imrkhn03.cathode.stick.apps.AppCatalog
import io.github.imrkhn03.cathode.stick.apps.StoreLogos
import io.github.imrkhn03.cathode.stick.apps.ShelfStore
import io.github.imrkhn03.cathode.stick.core.CommandHandler
import io.github.imrkhn03.cathode.stick.core.CommandServer
import io.github.imrkhn03.cathode.stick.core.HeatLog
import io.github.imrkhn03.cathode.stick.display.DisplayController
import io.github.imrkhn03.cathode.stick.input.InputEngine
import io.github.imrkhn03.cathode.stick.input.PointerController
import io.github.imrkhn03.cathode.stick.media.MediaHub
import io.github.imrkhn03.cathode.stick.overlay.Osd
import io.github.imrkhn03.cathode.stick.overlay.TvOverlays
import io.github.imrkhn03.cathode.stick.shell.CaughtLinks
import io.github.imrkhn03.cathode.stick.shell.PhoneAssistant
import io.github.imrkhn03.cathode.stick.system.SystemControls
import io.github.imrkhn03.cathode.stick.features.StickFeatures
import io.github.imrkhn03.cathode.stick.notify.QuietMode
import io.github.imrkhn03.cathode.stick.recents.RecentApps
import io.github.imrkhn03.cathode.stick.power.PowerController
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine

interface StickRuntimeOwner {
    val stick: StickRuntime
}

val Context.stick: StickRuntime get() = (applicationContext as StickRuntimeOwner).stick

/** The activities the stick starts, which live in modules this one cannot see. */
class StickActivities(
    val tv: Class<out Activity>,
    val entry: Class<out Activity>,
    val player: Class<out Activity>? = null,
    val panel: Class<out Activity>? = null,
    val web: Class<out Activity>? = null,
    val ambient: Class<out Activity>? = null,
    val putIo: Class<out Activity>? = null,
)

data class PairingRequest(val deviceName: String, val code: String)

class PairingBoard : PairingPrompt {
    private val state = MutableStateFlow<PairingRequest?>(null)

    val request: StateFlow<PairingRequest?> get() = state

    override fun show(deviceName: String, code: String) {
        state.value = PairingRequest(deviceName, code)
    }

    override fun dismiss() {
        state.value = null
    }
}

class StickRuntime(context: Context, val activities: StickActivities, admin: ComponentName) {
    private val app = context.applicationContext
    val ownPackage: String = app.packageName

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = StickSettings(app)
    val policy = DevicePolicy(app, admin)
    val secureSettings = SecureSettings(app)
    val registry = DeviceRegistry(KeystoreBlobStore(File(app.filesDir, "paired.bin"), "cathode.paired"))
    val pairing = PairingBoard()
    val displays = DisplayController(app, activities)
    val apps = AppCatalog(app, scope)
    val storeLogos = StoreLogos(app)
    val shelf = ShelfStore(app, scope)
    val recents = RecentApps(app, scope, apps, displays)
    val adapters = InstalledAdapters(File(app.filesDir, "adapters"))
    val catalogue: Catalogue get() = adapters.catalogue
    val launcher = LauncherBridge()
    val panels = Panels(app, displays, activities)
    val input = InputEngine()
    val focus = FocusTracker(displays, app.packageName)
    val pointer = PointerController(displays, CoroutineScope(SupervisorJob() + Dispatchers.Main))
    val media = MediaHub(app)
    val osd = Osd(scope)
    val system = SystemControls(app, policy, secureSettings)
    val shell = system.privilegedShell(displays)
    val assistant = PhoneAssistant(
        app,
        shell.client,
        displays,
        scope,
        playing = { media.nowPlaying.value?.let { Triple(it.app, it.title, it.playing) } },
        lastInputMs = { features.attention.state.value.lastInputMs },
    )
    val capture = SoundCapture(app, displays, shell)
    val quiet = QuietMode(app, admin)

    @Volatile
    var overlays: TvOverlays? = null
    val power = PowerController(app, policy, input)
    val heat = HeatLog(File(app.filesDir, "heat.csv"))
    val device = AndroidStickDevice(app, this)
    val caughtLinks = CaughtLinks(
        wanted = combine(settings.prefs, displays.displays) { prefs, shown ->
            prefs.youtube == YouTubeRoute.TV_PAGE && shown.external != null
        },
        open = { link -> device.open(link, mime = null, title = null) },
    )
    val pictures = Pictures(app) { features.net }
    val features = StickFeatures(app, this)
    val ambient = AmbientController(app, this)
    val ambientFeed = AmbientFeed(app, this)
    val handler = CommandHandler(device, features.all) { features.attention.noteInput() }
    val server = CommandServer(
        acceptor = StickLinkAcceptor(registry, PairingGate { SystemClock.elapsedRealtime() }, pairing) {
            System.currentTimeMillis()
        },
        registry = registry,
        handler = handler,
        device = device,
        features = features.all,
    )
}
