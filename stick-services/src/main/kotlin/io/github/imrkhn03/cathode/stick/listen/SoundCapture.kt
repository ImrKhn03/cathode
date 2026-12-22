package io.github.imrkhn03.cathode.stick.listen

import android.os.Build
import android.app.Activity
import android.content.Context
import android.content.Intent
import io.github.imrkhn03.cathode.stick.display.DisplayController
import io.github.imrkhn03.cathode.stick.shell.PrivilegedShell
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class CaptureState { IDLE, ASKING, CAPTURING, REFUSED }

/**
 * The TV's sound as 20 ms frames of 48 kHz stereo PCM, for private listening and live subtitles. Capture
 * runs while anyone holds it. Android asks the owner once per capture; with the privileged shell running the
 * answer is already yes, and without it the question appears on the TV for the remote to answer.
 */
class SoundCapture internal constructor(
    private val context: Context,
    private val displays: DisplayController,
    private val shell: PrivilegedShell,
) {
    private val pcm = MutableSharedFlow<ByteArray>(extraBufferCapacity = BUFFERED_FRAMES, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val status = MutableStateFlow(CaptureState.IDLE)
    private val mutex = Mutex()
    private val holders = mutableSetOf<String>()
    private var consent: CompletableDeferred<Intent?>? = null

    val frames: SharedFlow<ByteArray> = pcm.asSharedFlow()
    val state: StateFlow<CaptureState> = status.asStateFlow()

    /** True once sound is flowing. [holder] names who needs it, so each can let go on its own. */
    suspend fun hold(holder: String): Boolean = mutex.withLock {
        if (status.value == CaptureState.CAPTURING) {
            holders += holder
            return true
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            status.value = CaptureState.REFUSED
            return false
        }
        status.value = CaptureState.ASKING
        shell.allowSoundCapture()
        val waiting = CompletableDeferred<Intent?>().also { consent = it }
        val asked = displays.launchOnTv(Intent(context, CaptureConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val answer = if (asked) withTimeoutOrNull(CONSENT_TIMEOUT_MS) { waiting.await() } else null
        consent = null
        if (answer == null) {
            status.value = CaptureState.REFUSED
            return false
        }
        context.startForegroundService(Intent(context, SoundCaptureService::class.java).putExtra(SoundCaptureService.EXTRA_CONSENT, answer))
        holders += holder
        status.value = CaptureState.CAPTURING
        true
    }

    suspend fun release(holder: String) = mutex.withLock {
        if (!holders.remove(holder) || holders.isNotEmpty()) return@withLock
        context.stopService(Intent(context, SoundCaptureService::class.java))
        status.value = CaptureState.IDLE
    }

    internal fun answered(resultCode: Int, data: Intent?) {
        consent?.complete(if (resultCode == Activity.RESULT_OK) data else null)
    }

    internal fun deliver(frame: ByteArray) {
        pcm.tryEmit(frame)
    }

    /** The service stopped on its own, such as when Android revoked the capture. */
    internal fun ended() {
        holders.clear()
        status.value = CaptureState.IDLE
    }

    private companion object {
        const val BUFFERED_FRAMES = 50
        const val CONSENT_TIMEOUT_MS = 60_000L
    }
}
