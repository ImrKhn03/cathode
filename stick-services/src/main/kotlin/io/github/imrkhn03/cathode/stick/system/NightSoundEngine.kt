package io.github.imrkhn03.cathode.stick.system

import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import io.github.imrkhn03.cathode.stick.core.soundShape
import io.github.imrkhn03.cathode.stick.core.VolumeBoost
import io.github.imrkhn03.cathode.stick.core.SoundShape
import androidx.annotation.RequiresApi
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.github.imrkhn03.cathode.stick.core.NightTuning
import io.github.imrkhn03.cathode.stick.core.Squeeze
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.imrkhn03.cathode.stick.core.NightSound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [sessions] counts the players night mode is shaping, the whole output mix included. */
data class NightSoundState(val level: NightSound = NightSound.OFF, val sessions: Int = 0, val wholeMix: Boolean = false)

/**
 * Night mode and the volume boost: Android's dynamics processor on the phone's whole output mix. Where the
 * phone will not let the mix be shaped, each app's own audio session is shaped instead, when the app announces
 * one, the way equaliser apps do. It needs no privileged shell.
 */
class NightSoundEngine internal constructor(
    private val context: Context,
    private val store: SystemStore,
    private val scope: CoroutineScope,
) {
    private class Shaped(val effect: DynamicsProcessing, val night: NightTuning?)

    private val effects = mutableMapOf<Int, Shaped>()
    private val announced = mutableSetOf<Int>()
    private val state = MutableStateFlow(NightSoundState())
    private val chosenBoost = MutableStateFlow(VolumeBoost.OFF)

    val level: StateFlow<NightSound> = store.data.map { NightSound.parse(it[SystemStore.NIGHT_SOUND]) }
        .stateIn(scope, SharingStarted.Eagerly, NightSound.OFF)

    /** Held here and saved behind, so each press of a volume button sees what the press before it chose. */
    val boost: StateFlow<VolumeBoost> = chosenBoost.asStateFlow()

    val night: StateFlow<NightSoundState> = state.asStateFlow()

    private val sessions = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR)
            if (session <= 0) return
            when (intent.action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> announced += session
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                    announced -= session
                    detach(session)
                }
            }
            apply(soundShape(level.value, boost.value))
        }
    }

    /** An effect on the output mix belongs to the output it was made on, so a monitor plugged back in gets a new one. */
    private val outputs = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = remake()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = remake()
    }

    init {
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        ContextCompat.registerReceiver(context, sessions, filter, ContextCompat.RECEIVER_EXPORTED)
        scope.launch {
            chosenBoost.value = VolumeBoost.parse(store.data.first()[SystemStore.VOLUME_BOOST])
            withContext(Dispatchers.Main) {
                context.getSystemService(AudioManager::class.java).registerAudioDeviceCallback(outputs, Handler(Looper.getMainLooper()))
            }
            combine(level, boost, ::soundShape).collect { shape -> withContext(Dispatchers.Main) { apply(shape) } }
        }
    }

    suspend fun setLevel(level: NightSound) = store.put(SystemStore.NIGHT_SOUND, level.name)

    fun setBoost(boost: VolumeBoost) {
        chosenBoost.value = boost
        scope.launch { store.put(SystemStore.VOLUME_BOOST, boost.name) }
    }

    private fun remake() {
        if (effects.isEmpty()) return
        effects.keys.toList().forEach(::detach)
        apply(soundShape(level.value, boost.value))
    }

    private fun apply(shape: SoundShape?) {
        if (shape == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            effects.keys.toList().forEach(::detach)
        } else {
            shapeSession(WHOLE_MIX, shape)
            // The mix already carries every app's sound, so shaping an app's session too would add the boost twice.
            val wanted = if (WHOLE_MIX in effects) emptySet() else announced.toSet()
            effects.keys.filter { it != WHOLE_MIX && it !in wanted }.forEach(::detach)
            wanted.forEach { shapeSession(it, shape) }
        }
        publish()
        Log.i(TAG, "Sound: ${shape?.let { "boost ${it.boostDb} dB, night mode ${it.night != null}" } ?: "left as it is"}, shaping ${effects.keys}")
    }

    /** A change of boost alone retunes the effect that is already there, so the sound does not drop out between steps. */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun shapeSession(session: Int, shape: SoundShape) {
        val held = effects[session]
        if (held != null && held.night == shape.night && retune(held.effect, shape)) return
        detach(session)
        effects[session] = try {
            Shaped(DynamicsProcessing(PRIORITY, session, config(shape)).apply { tune(this, shape) }, shape.night)
        } catch (e: RuntimeException) {
            Log.w(TAG, "The sound of audio session $session cannot be shaped", e)
            return
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun retune(effect: DynamicsProcessing, shape: SoundShape): Boolean = try {
        effect.hasControl().also { if (it) tune(effect, shape) }
    } catch (_: RuntimeException) {
        false
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun tune(effect: DynamicsProcessing, shape: SoundShape) {
        effect.setInputGainAllChannelsTo(shape.inputGainDb)
        shape.squeeze?.let { effect.setMbcBandAllChannelsTo(0, band(it)) }
        effect.setLimiterAllChannelsTo(limiter(shape))
        effect.enabled = true
    }

    private fun detach(session: Int) {
        effects.remove(session)?.effect?.release()
    }

    private fun publish() {
        state.value = state.value.copy(level = level.value, sessions = effects.size, wholeMix = WHOLE_MIX in effects)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun band(squeeze: Squeeze) = DynamicsProcessing.MbcBand(
        true, TOP_HZ, squeeze.attackMs, squeeze.releaseMs, squeeze.ratio, squeeze.thresholdDb,
        KNEE_DB, NOISE_GATE_DB, 1f, 0f, squeeze.makeUpGainDb,
    )

    @RequiresApi(Build.VERSION_CODES.P)
    private fun limiter(shape: SoundShape) =
        DynamicsProcessing.Limiter(true, true, 0, LIMITER_ATTACK_MS, LIMITER_RELEASE_MS, LIMITER_RATIO, shape.limiterDb, 0f)

    @RequiresApi(Build.VERSION_CODES.P)
    private fun config(shape: SoundShape): DynamicsProcessing.Config {
        val limiter = limiter(shape)
        val tuning = shape.night
            ?: return DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, CHANNELS, false, 0, true, 1, false, 0, true,
            ).setLimiterAllChannelsTo(limiter).build()
        val eq = DynamicsProcessing.Eq(true, true, EQ_BANDS).apply {
            setBand(0, DynamicsProcessing.EqBand(true, tuning.rumbleBelowHz, tuning.rumbleCutDb))
            setBand(1, DynamicsProcessing.EqBand(true, tuning.dialogueLowHz, 0f))
            setBand(2, DynamicsProcessing.EqBand(true, tuning.dialogueHighHz, tuning.dialogueGainDb))
            setBand(3, DynamicsProcessing.EqBand(true, TOP_HZ, 0f))
        }
        val compressor = DynamicsProcessing.Mbc(true, true, 1).apply {
            setBand(
                0,
                DynamicsProcessing.MbcBand(
                    true, TOP_HZ, tuning.attackMs, tuning.releaseMs, tuning.ratio, tuning.thresholdDb,
                    KNEE_DB, NOISE_GATE_DB, 1f, 0f, tuning.makeUpGainDb,
                ),
            )
        }
        return DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, CHANNELS, true, EQ_BANDS, true, 1, false, 0, true,
        ).setPreEqAllChannelsTo(eq).setMbcAllChannelsTo(compressor).setLimiterAllChannelsTo(limiter).build()
    }

    private companion object {
        const val TAG = "Cathode"
        const val WHOLE_MIX = 0
        const val PRIORITY = 0
        const val CHANNELS = 2
        const val EQ_BANDS = 4
        const val TOP_HZ = 20_000f
        const val KNEE_DB = 6f
        const val NOISE_GATE_DB = -90f
        const val LIMITER_ATTACK_MS = 1f
        const val LIMITER_RELEASE_MS = 60f
        const val LIMITER_RATIO = 10f
    }
}
