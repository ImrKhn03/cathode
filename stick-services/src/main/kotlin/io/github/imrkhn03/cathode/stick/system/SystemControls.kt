package io.github.imrkhn03.cathode.stick.system

import io.github.imrkhn03.cathode.stick.display.DisplayController
import io.github.imrkhn03.cathode.stick.shell.PrivilegedShell
import android.content.Context
import io.github.imrkhn03.cathode.stick.admin.DevicePolicy
import io.github.imrkhn03.cathode.stick.admin.SecureSettings
import io.github.imrkhn03.cathode.stick.core.TextSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class AccessibilityChoices(
    val textSize: TextSize = TextSize.NORMAL,
    val highContrastFocus: Boolean = false,
    val reducedMotion: Boolean = false,
)

/** The phone-wide switches the TV's settings pages change: Wi-Fi, Bluetooth, sound, time, privacy, apps. */
class SystemControls(
    val context: Context,
    val policy: DevicePolicy,
    val secureSettings: SecureSettings,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = SystemStore(context)
    private val settings = SettingsAccess(context, secureSettings)

    val owner = OwnerPolicy(context, policy)
    val wifi = WifiControl(context, owner)
    val network = NetworkControl(context, owner, settings, store)
    val bluetooth = BluetoothControl(context)
    val picture = PictureControl(context, owner, settings, store, scope)
    val sound = SoundControl(context, settings, store, scope)
    val nightSound = NightSoundEngine(context, store, scope)

    fun privilegedShell(displays: DisplayController) = PrivilegedShell(context, displays, store)
    val apps = AppControl(context, owner)
    val accounts = AccountControl(context)
    val clock = ClockControl(context, owner, settings)
    val privacy = PrivacyControl(context, owner)
    val device = DeviceControl(context, owner)

    val accessibility: StateFlow<AccessibilityChoices> = store.data.map { stored ->
        AccessibilityChoices(
            textSize = TextSize.entries.firstOrNull { it.name == stored[SystemStore.TEXT_SIZE] } ?: TextSize.NORMAL,
            highContrastFocus = stored[SystemStore.HIGH_CONTRAST_FOCUS] ?: false,
            reducedMotion = stored[SystemStore.REDUCED_MOTION] ?: false,
        )
    }.stateIn(scope, SharingStarted.Eagerly, AccessibilityChoices())

    /**
     * One switch over the phone's own cameras and microphones: off, no feature may open them. It reads as off
     * until the stored choice has loaded, so nothing listens before the household's answer is known.
     */
    val sensors: StateFlow<Boolean> = store.data.map { it[SystemStore.SENSORS] ?: true }.stateIn(scope, SharingStarted.Eagerly, false)

    suspend fun setSensors(on: Boolean) = store.put(SystemStore.SENSORS, on)

    suspend fun setTextSize(size: TextSize) = store.put(SystemStore.TEXT_SIZE, size.name)

    suspend fun setHighContrastFocus(on: Boolean) = store.put(SystemStore.HIGH_CONTRAST_FOCUS, on)

    suspend fun setReducedMotion(on: Boolean) = store.put(SystemStore.REDUCED_MOTION, on)
}
