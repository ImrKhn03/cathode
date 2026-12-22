package io.github.imrkhn03.cathode.putio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Where the put.io link is kept. On the stick it is the owner's sealed key store. */
interface PutIoLogin {
    val token: String?

    /** Needed only to link by code. The owner gets one by registering an app at put.io. */
    val appId: String?

    fun keep(token: String)

    fun forget()
}

/** What the TV's player needs. [key] names the file for resuming; [startMs] is where put.io left it. */
data class PutIoPlayback(val title: String, val url: String, val mime: String, val key: String, val startMs: Long?)

fun interface PutIoScreen {
    suspend fun play(playback: PutIoPlayback): Boolean
}

sealed interface PutIoLink {
    data object Unlinked : PutIoLink

    data class Waiting(val code: String, val qrCodeUrl: String?) : PutIoLink

    data class Linked(val username: String?) : PutIoLink

    /** The stored link stopped working, usually because it was revoked at put.io. */
    data object Rejected : PutIoLink
}

/** What to tell put.io about how far a file was watched. */
sealed interface PutIoProgress {
    data object Nothing : PutIoProgress

    data class At(val seconds: Long) : PutIoProgress

    /** put.io's apps read a resume point of one second as watched to the end. */
    data object Watched : PutIoProgress
}

fun putIoProgress(positionMs: Long, durationMs: Long?): PutIoProgress = when {
    durationMs != null && durationMs > 0 && positionMs >= durationMs * WATCHED_SHARE -> PutIoProgress.Watched
    positionMs < MIN_PROGRESS_MS -> PutIoProgress.Nothing
    else -> PutIoProgress.At(positionMs / 1_000)
}

fun putIoKey(fileId: Long): String = "$KEY_PREFIX$fileId"

fun putIoFileOf(key: String): Long? = key.takeIf { it.startsWith(KEY_PREFIX) }?.removePrefix(KEY_PREFIX)?.toLongOrNull()?.takeIf { it > 0 }

/**
 * put.io on the TV: linking, browsing and playing. Linking by code polls put.io until the viewer has typed
 * the code in at put.io/link, or gives up after [linkTimeoutMs].
 */
class PutIo(
    val client: PutIoClient,
    private val login: PutIoLogin,
    private val screen: PutIoScreen,
    private val scope: CoroutineScope,
    private val clientName: String,
    private val pollMs: Long = POLL_MS,
    private val linkTimeoutMs: Long = LINK_TIMEOUT_MS,
) {
    private val state = MutableStateFlow<PutIoLink>(if (login.token != null) PutIoLink.Linked(null) else PutIoLink.Unlinked)
    private var linking: Job? = null
    private var account: Pair<String, PutIoAccount>? = null

    val link: StateFlow<PutIoLink> get() = state

    val canLinkByCode: Boolean get() = login.appId != null

    /** Checks the stored link still works and learns whose it is. */
    suspend fun refresh() {
        if (login.token == null) {
            if (state.value !is PutIoLink.Waiting) state.value = PutIoLink.Unlinked
            account = null
            return
        }
        try {
            state.value = PutIoLink.Linked(account().username)
        } catch (e: PutIoException) {
            if (e.reason == PutIoException.Reason.SIGNED_OUT) state.value = PutIoLink.Rejected
        }
    }

    suspend fun startLinking(): PutIoLink.Waiting {
        val appId = login.appId ?: throw PutIoException(PutIoException.Reason.NOT_FOUND, "Add a put.io app ID first, or paste a token")
        val code = client.requestLinkCode(appId, clientName)
        val waiting = PutIoLink.Waiting(code.code, code.qrCodeUrl)
        linking?.cancel()
        state.value = waiting
        linking = scope.launch { awaitLink(code.code) }
        return waiting
    }

    fun cancelLinking() {
        linking?.cancel()
        linking = null
        if (state.value is PutIoLink.Waiting) state.value = PutIoLink.Unlinked
    }

    suspend fun linkWithToken(token: String): PutIoLink.Linked {
        val text = token.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() || it.isISOControl() } || text.length > MAX_TOKEN) {
            throw PutIoException(PutIoException.Reason.NOT_FOUND, "That is not a put.io token")
        }
        val linked = linked(text)
        linking?.cancel()
        return linked
    }

    private suspend fun linked(token: String): PutIoLink.Linked {
        val checked = client.account(withToken = token)
        login.keep(token)
        account = token to checked
        return PutIoLink.Linked(checked.username).also { state.value = it }
    }

    fun unlink() {
        linking?.cancel()
        login.forget()
        account = null
        state.value = PutIoLink.Unlinked
    }

    suspend fun list(parentId: Long): PutIoFolder = guarded { client.list(parentId) }

    suspend fun search(query: String): List<PutIoFile> = guarded { client.search(query) }

    suspend fun playback(fileId: Long): PutIoPlayback = guarded {
        val file = client.file(fileId)
        val who = account()
        val (url, mime) = when (file.kind) {
            PutIoKind.VIDEO -> putIoVideoUrl(client.baseUrl, file.id, who) to HLS_MIME
            PutIoKind.AUDIO -> putIoAudioUrl(client.baseUrl, file.id, who) to MP3_MIME
            else -> throw PutIoException(PutIoException.Reason.NOT_FOUND, "Only videos and music play on the TV")
        }
        val startSeconds = file.startFromSeconds ?: client.startFrom(file.id)
        PutIoPlayback(putIoTitle(file.name, file.kind), url, mime, putIoKey(file.id), startSeconds?.let { it * 1_000 })
    }

    suspend fun play(fileId: Long): PutIoPlayback {
        val playback = playback(fileId)
        if (!screen.play(playback)) throw PutIoException(PutIoException.Reason.UNAVAILABLE, "The TV could not start the player")
        return playback
    }

    /** The next episode after the one under [key], ready to play. Null when there is none. */
    suspend fun upNext(key: String): PutIoPlayback? {
        val id = putIoFileOf(key) ?: return null
        return guarded { client.nextVideo(id)?.let { playback(it) } }
    }

    /** Tells put.io how far [key] was watched, so its own apps pick up from the same place. */
    suspend fun noteProgress(key: String, positionMs: Long, durationMs: Long?) {
        val id = putIoFileOf(key) ?: return
        if (login.token == null) return
        val seconds = when (val progress = putIoProgress(positionMs, durationMs)) {
            PutIoProgress.Nothing -> return
            PutIoProgress.Watched -> 1L
            is PutIoProgress.At -> progress.seconds
        }
        try {
            guarded { client.saveStartFrom(id, seconds) }
        } catch (_: PutIoException) {
        }
    }

    private suspend fun account(): PutIoAccount {
        val token = login.token ?: throw PutIoException(PutIoException.Reason.SIGNED_OUT, "put.io is not linked")
        account?.let { (forToken, known) -> if (forToken == token) return known }
        return client.account(withToken = token).also { account = token to it }
    }

    private suspend fun awaitLink(code: String) {
        repeat((linkTimeoutMs / pollMs).toInt().coerceAtLeast(1)) {
            delay(pollMs)
            val token = try {
                client.linkedToken(code)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PutIoException) {
                if (e.reason == PutIoException.Reason.NOT_FOUND) return giveUp() else null
            } ?: return@repeat
            try {
                linked(token)
            } catch (_: PutIoException) {
                giveUp()
            }
            return
        }
        giveUp()
    }

    private fun giveUp() {
        if (state.value is PutIoLink.Waiting) state.value = PutIoLink.Unlinked
    }

    private suspend fun <T> guarded(block: suspend () -> T): T = try {
        block()
    } catch (e: PutIoException) {
        if (e.reason == PutIoException.Reason.SIGNED_OUT && login.token != null) state.value = PutIoLink.Rejected
        throw e
    }

    companion object {
        const val HLS_MIME = "application/x-mpegURL"
        const val MP3_MIME = "audio/mpeg"
        private const val POLL_MS = 5_000L
        private const val LINK_TIMEOUT_MS = 10 * 60_000L
        private const val MAX_TOKEN = 512
    }
}

private const val KEY_PREFIX = "putio:"
private const val WATCHED_SHARE = 0.95
private const val MIN_PROGRESS_MS = 15_000L
