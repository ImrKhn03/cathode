package io.github.imrkhn03.cathode.stick.features

import android.content.Context
import android.media.AudioManager
import io.github.imrkhn03.cathode.automation.ActionSink
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.volumeStepFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What routines, timers and alarms do to the TV. Commands go through the same handler a remote's do, with the owner's rights. */
internal class StickActions(context: Context, private val runtime: StickRuntime, private val scenes: suspend (String) -> Boolean) : ActionSink {
    private val audio = context.getSystemService(AudioManager::class.java)

    override suspend fun send(command: Command): Boolean = runtime.handler.handle(SELF, command) !is Reply.Error

    override suspend fun volume(): Int = withContext(Dispatchers.Main) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    }

    override suspend fun setVolume(level: Int): Boolean = withContext(Dispatchers.Main) {
        runtime.system.sound.setVolume(volumeStepFor(level, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))) == null
    }

    /** The phone's own brightness does not reach the monitor, so the TV dims with the tint layer drawn over it. */
    override suspend fun setBrightness(percent: Int): Boolean {
        runtime.system.picture.setDimming(100 - percent.coerceIn(0, 100))
        return true
    }

    override suspend fun pause(): Boolean = withContext(Dispatchers.Main) { runtime.media.pause() }

    override suspend fun resume(): Boolean = withContext(Dispatchers.Main) { runtime.media.play() }

    override suspend fun scene(name: String): Boolean = scenes(name)

    override suspend fun reboot(): Boolean = withContext(Dispatchers.Main) { runtime.system.device.restart() == null }

    companion object {
        val SELF = Caller(deviceId = "cathode", name = "Cathode", role = DeviceRole.OWNER)
    }
}
