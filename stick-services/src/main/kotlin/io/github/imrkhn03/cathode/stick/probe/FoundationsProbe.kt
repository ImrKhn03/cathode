package io.github.imrkhn03.cathode.stick.probe

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaDrm
import android.media.MediaDrmException
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.ProbeLine
import io.github.imrkhn03.cathode.stick.core.ProbeReport
import io.github.imrkhn03.cathode.stick.core.Verdict
import io.github.imrkhn03.cathode.stick.core.judgeHdcp
import io.github.imrkhn03.cathode.stick.core.judgeHeat
import io.github.imrkhn03.cathode.stick.core.judgeStrategy
import io.github.imrkhn03.cathode.stick.core.judgeWidevine
import io.github.imrkhn03.cathode.stick.input.CathodeIme
import java.util.UUID

class FoundationsProbe(private val context: Context, private val runtime: StickRuntime) {
    fun run(): ProbeReport = ProbeReport(device() + displays() + streaming() + control() + sound() + power())

    private fun device() = listOf(
        ProbeLine("Device", "Model", "${Build.MANUFACTURER} ${Build.MODEL}"),
        ProbeLine("Device", "Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"),
        ProbeLine("Device", "Build", Build.DISPLAY),
    )

    private fun displays(): List<ProbeLine> {
        val state = runtime.displays.displays.value
        val all = context.getSystemService(DisplayManager::class.java).displays.map { display ->
            val modes = display.supportedModes.joinToString(", ") {
                "${it.physicalWidth}x${it.physicalHeight}@${"%.0f".format(it.refreshRate)}"
            }
            val kind = buildList {
                if (display.displayId == Display.DEFAULT_DISPLAY) add("phone panel")
                if (display.flags and Display.FLAG_PRESENTATION != 0) add("presentation")
                if (display.flags and Display.FLAG_SECURE != 0) add("secure")
                if (display.flags and Display.FLAG_PRIVATE != 0) add("private")
                if (display.isHdr) add("HDR")
            }.joinToString("/")
            ProbeLine("Display", "#${display.displayId} ${display.name}", modes, note = kind.ifEmpty { null })
        }
        val monitor = state.external
        val refresh = when {
            monitor == null -> ProbeLine("Display", "Refresh rate", "no screen attached", Verdict.WARN)
            monitor.modes.any { it.refreshRate > SIXTY_HZ } ->
                ProbeLine("Display", "Refresh rate", "above 60 Hz offered", Verdict.PASS)
            else -> ProbeLine("Display", "Refresh rate", "60 Hz at most over this cable", Verdict.INFO)
        }
        return all + listOf(
            ProbeLine("Display", "DeX active", state.dexActive.toString()),
            ProbeLine("Display", "Apps may open on the monitor", state.canLaunchOnExternal.toString()),
            judgeStrategy(monitor != null, state.strategy, state.mirrorProblem),
            refresh,
        )
    }

    private fun streaming(): List<ProbeLine> {
        if (!MediaDrm.isCryptoSchemeSupported(WIDEVINE)) return listOf(judgeWidevine(null))
        val drm = try {
            MediaDrm(WIDEVINE)
        } catch (_: MediaDrmException) {
            return listOf(judgeWidevine(null))
        }
        try {
            return listOf(
                judgeWidevine(property(drm, "securityLevel")),
                judgeHdcp(property(drm, "hdcpLevel").takeIf { runtime.displays.displays.value.external != null }),
                ProbeLine("Streaming", "Highest HDCP this phone supports", property(drm, "maxHdcpLevel") ?: "unknown"),
            )
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                drm.close()
            } else {
                @Suppress("DEPRECATION")
                drm.release()
            }
        }
    }

    private fun property(drm: MediaDrm, name: String): String? = try {
        drm.getPropertyString(name).takeIf { it.isNotEmpty() }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IllegalStateException) {
        null
    }

    private fun control(): List<ProbeLine> {
        val ime = ComponentName(context, CathodeIme::class.java)
        val hiddenApis = Settings.Global.getInt(context.contentResolver, "hidden_api_policy", 0) == 1
        return listOf(
            flag("Control", "Device Owner", runtime.policy.isDeviceOwner, "run scripts/provision.sh"),
            flag("Control", "Secure settings access", runtime.secureSettings.granted, "run scripts/provision.sh"),
            flag("Control", "Remote buttons (accessibility)", runtime.input.accessibilityReady, "switch on Cathode remote control in Accessibility"),
            flag("Control", "Remote keyboard", runtime.secureSettings.isInputMethodSelected(ime), "pick Cathode remote keyboard as the keyboard"),
            flag(
                "Control",
                "D-pad without root",
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                "below Android 13 focus is moved node by node, which some apps ignore",
                missing = Verdict.WARN,
            ),
            flag("Control", "Resolution override allowed", hiddenApis, "only the mirror strategy needs it", missing = Verdict.INFO),
        )
    }

    private fun sound(): List<ProbeLine> {
        val audio = context.getSystemService(AudioManager::class.java)
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val names = outputs.joinToString(", ") { outputName(it.type) }.ifEmpty { "none" }
        val toMonitor = outputs.any { it.type == AudioDeviceInfo.TYPE_HDMI || it.type == AudioDeviceInfo.TYPE_USB_DEVICE }
        return listOf(
            ProbeLine("Sound", "Outputs", names),
            ProbeLine(
                "Sound",
                "Audio to the monitor",
                toMonitor.toString(),
                if (toMonitor) Verdict.PASS else Verdict.WARN,
                "use Bluetooth or the phone speaker".takeUnless { toMonitor },
            ),
            ProbeLine(
                "Sound",
                "Volume from the remote",
                if (audio.isVolumeFixed) "fixed by the system" else "adjustable",
                if (audio.isVolumeFixed) Verdict.WARN else Verdict.PASS,
                "set the level on the monitor instead".takeIf { audio.isVolumeFixed },
            ),
        )
    }

    private fun power(): List<ProbeLine> {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val stayOn = Settings.Global.getInt(context.contentResolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0) != 0
        val manager = context.getSystemService(PowerManager::class.java)
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) manager.currentThermalStatus else 0
        return listOf(
            flag("Power", "Charging through the hub", plugged, "the battery will drain while playing", missing = Verdict.WARN),
            flag("Power", "Stays awake while powered", stayOn, "run scripts/provision.sh", missing = Verdict.WARN),
            ProbeLine(
                "Heat",
                "Thermal status now",
                thermal.toString(),
                if (thermal >= PowerManager.THERMAL_STATUS_SEVERE) Verdict.FAIL else Verdict.PASS,
            ),
            judgeHeat(runtime.heat.read()),
        )
    }

    private fun flag(section: String, name: String, ok: Boolean, fix: String, missing: Verdict = Verdict.FAIL) =
        ProbeLine(section, name, if (ok) "yes" else "no", if (ok) Verdict.PASS else missing, fix.takeUnless { ok })

    private fun outputName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_HDMI -> "HDMI/DisplayPort"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "phone speaker"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "headphones"
        else -> "type $type"
    }

    private companion object {
        val WIDEVINE: UUID = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")
        const val SIXTY_HZ = 61f
    }
}
