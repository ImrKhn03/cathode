package io.github.imrkhn03.cathode.tv.ambient

import android.annotation.SuppressLint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import io.github.imrkhn03.cathode.stick.stick
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The TV's idle screen. Any key, or the idle ladder waking up, closes it. */
class AmbientActivity : ComponentActivity(), SensorEventListener {
    private var lux by mutableStateOf<Float?>(null)
    private var leaving by mutableStateOf(false)
    private val sensors by lazy { getSystemService(SensorManager::class.java) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        val stick = stick
        setContent { AmbientScreen(stick, lux = { lux }, leaving = { leaving }) }
        lifecycleScope.launch { stick.ambient.dismissals.collect { leave() } }
    }

    override fun onResume() {
        super.onResume()
        stick.ambient.shown(true)
        sensors?.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onPause() {
        stick.ambient.shown(false)
        sensors?.unregisterListener(this)
        if (!isFinishing) finish()
        super.onPause()
    }

    @SuppressLint("RestrictedApi") // Activity.dispatchKeyEvent is public; androidx marks only its own override.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) leave()
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) leave()
        return true
    }

    override fun onSensorChanged(event: SensorEvent) {
        lux = event.values.firstOrNull()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun leave() {
        if (leaving) return
        leaving = true
        lifecycleScope.launch {
            delay(LEAVE_MS)
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, android.R.anim.fade_out)
        }
    }

    private companion object {
        const val LEAVE_MS = 260L
    }
}
