package io.github.imrkhn03.cathode

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.imrkhn03.cathode.remote.RemoteActivity
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.StickService
import io.github.imrkhn03.cathode.stick.core.AppRole
import io.github.imrkhn03.cathode.stick.core.DisplayStrategy
import io.github.imrkhn03.cathode.stick.input.CathodeAccessibilityService
import io.github.imrkhn03.cathode.stick.input.CathodeIme
import io.github.imrkhn03.cathode.stick.media.CathodeNotificationListener
import io.github.imrkhn03.cathode.stick.stick
import io.github.imrkhn03.cathode.tv.StandbyActivity
import kotlinx.coroutines.launch

class EntryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = stick
        lifecycleScope.launch {
            runtime.displays.setPreference(runtime.settings.current().strategy)
            when (StickService.role(runtime)) {
                AppRole.TV -> {
                    prepareStick(runtime)
                    StickService.start(this@EntryActivity)
                    val strategy = runtime.displays.displays.value.strategy
                    if (strategy == DisplayStrategy.EXTENDED || strategy == DisplayStrategy.DEX) {
                        runtime.displays.showPanelGuard()
                    }
                    runtime.displays.showLauncher()
                }
                AppRole.STANDBY -> {
                    prepareStick(runtime)
                    StickService.start(this@EntryActivity)
                    startActivity(Intent(this@EntryActivity, StandbyActivity::class.java))
                }
                AppRole.REMOTE -> {
                    StickService.stop(this@EntryActivity)
                    startActivity(Intent(this@EntryActivity, RemoteActivity::class.java))
                }
            }
            finish()
        }
    }

    /** Every step here is safe to repeat and does nothing on a phone that has not been provisioned. */
    private fun prepareStick(runtime: StickRuntime) {
        val home = ComponentName(this, "$packageName.HomeAlias")
        if (runtime.policy.isDeviceOwner) {
            packageManager.setComponentEnabledSetting(
                home,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            runtime.policy.applyStickPolicies(home)
        }
        runtime.secureSettings.enableAccessibilityService(ComponentName(this, CathodeAccessibilityService::class.java))
        runtime.secureSettings.selectInputMethod(ComponentName(this, CathodeIme::class.java))
        runtime.secureSettings.enableNotificationListener(ComponentName(this, CathodeNotificationListener::class.java))
        runtime.secureSettings.allowHiddenApis()
        runtime.media.start()
    }
}
