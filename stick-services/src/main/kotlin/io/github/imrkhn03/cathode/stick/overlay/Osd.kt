package io.github.imrkhn03.cathode.stick.overlay

import android.accessibilityservice.AccessibilityService
import android.view.Display
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** [boostDb] is the extra loudness on top of a full volume, or 0. */
data class VolumeLevel(val level: Int, val max: Int, val muted: Boolean, val boostDb: Int = 0)

/** Draws over whatever app is on the TV. The launcher module implements it; this module decides when. */
interface TvOverlays {
    fun attach(service: AccessibilityService, display: Display)
    fun detach()
}

/** Short-lived on-screen displays. */
class Osd(private val scope: CoroutineScope) {
    private val volumeState = MutableStateFlow<VolumeLevel?>(null)
    private var clearing: Job? = null

    val volume: StateFlow<VolumeLevel?> get() = volumeState

    fun showVolume(level: VolumeLevel) {
        volumeState.value = level
        clearing?.cancel()
        clearing = scope.launch {
            delay(VOLUME_SHOWN_MS)
            volumeState.value = null
        }
    }

    private companion object {
        const val VOLUME_SHOWN_MS = 1_800L
    }
}
