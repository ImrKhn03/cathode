package io.github.imrkhn03.cathode.stick.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.github.imrkhn03.cathode.stick.core.volumeCeiling
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SoundOutput(val name: String, val kind: String, val active: Boolean)

data class SoundState(
    val volume: Int = 0,
    val max: Int = 0,
    val muted: Boolean = false,
    val fixed: Boolean = false,
    val navigationSounds: Boolean = true,
    val outputs: List<SoundOutput> = emptyList(),
)

class SoundControl internal constructor(
    private val context: Context,
    private val settings: SettingsAccess,
    private val store: SystemStore,
    scope: CoroutineScope,
) {
    private val audio = context.getSystemService(AudioManager::class.java)

    val limit: StateFlow<Int> = store.data.map { it[SystemStore.VOLUME_LIMIT] ?: NO_LIMIT }
        .stateIn(scope, SharingStarted.Eagerly, NO_LIMIT)

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = holdToLimit()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(VOLUME_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        scope.launch { limit.collect { holdToLimit() } }
    }

    fun watch(): Flow<SoundState> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(read())
            }
        }
        val devices = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                trySend(read())
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                trySend(read())
            }
        }
        val changes = IntentFilter().apply {
            addAction(VOLUME_CHANGED)
            addAction(MUTE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_EXPORTED)
        audio.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
        trySend(read())
        awaitClose {
            context.unregisterReceiver(receiver)
            audio.unregisterAudioDeviceCallback(devices)
        }
    }.flowOn(Dispatchers.Main.immediate)

    fun read(): SoundState = SoundState(
        volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC),
        max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
        muted = audio.isStreamMute(AudioManager.STREAM_MUSIC),
        fixed = audio.isVolumeFixed,
        navigationSounds = settings.system(Settings.System.SOUND_EFFECTS_ENABLED) != "0",
        outputs = outputs(),
    )

    fun setVolume(step: Int): String? = change {
        val ceiling = volumeCeiling(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), limit.value)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, step.coerceIn(0, ceiling), 0)
    }

    fun setMuted(muted: Boolean): String? = change {
        val direction = if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
    }

    suspend fun setLimit(percent: Int) = store.put(SystemStore.VOLUME_LIMIT, percent.coerceIn(LOWEST_LIMIT, NO_LIMIT))

    fun setNavigationSounds(on: Boolean): String? {
        if (!settings.putSystem(Settings.System.SOUND_EFFECTS_ENABLED, if (on) "1" else "0")) return NO_SECURE_SETTINGS
        if (on) audio.loadSoundEffects() else audio.unloadSoundEffects()
        return null
    }

    /** Android lets only its own output list move the sound, so this opens that list. False when the build has none. */
    fun chooseOutput(launch: (Intent) -> Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return MediaRouter2.getInstance(context).showSystemOutputSwitcher()
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return launch(Intent(OUTPUT_PANEL).putExtra(OUTPUT_PANEL_PACKAGE, context.packageName))
    }

    private fun holdToLimit() {
        val ceiling = volumeCeiling(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), limit.value)
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) > ceiling) setVolume(ceiling)
    }

    private fun outputs(): List<SoundOutput> {
        val playing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
            audio.getAudioDevicesForAttributes(media).map { it.type }
        } else {
            emptyList()
        }
        return audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .mapNotNull { device ->
                val kind = outputKind(device.type) ?: return@mapNotNull null
                val name = device.productName?.toString()?.takeUnless { it == Build.MODEL || it.isBlank() } ?: kind
                SoundOutput(name, kind, active = device.type in playing)
            }
            .distinctBy { it.name to it.kind }
    }

    private fun outputKind(type: Int): String? = when (type) {
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC -> "Monitor"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_DOCK,
        -> "USB"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_HEARING_AID,
        -> "Bluetooth"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG -> "Headphone socket"
        else -> null
    }

    private inline fun change(call: () -> Unit): String? = try {
        call()
        null
    } catch (_: SecurityException) {
        "Android refused while Do Not Disturb is on."
    }

    private companion object {
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"
        const val OUTPUT_PANEL = "com.android.settings.panel.action.MEDIA_OUTPUT"
        const val OUTPUT_PANEL_PACKAGE = "com.android.settings.panel.extra.PACKAGE_NAME"
        const val NO_LIMIT = 100
        const val LOWEST_LIMIT = 20
    }
}
