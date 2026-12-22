package io.github.imrkhn03.cathode.tv.player

import androidx.compose.runtime.snapshotFlow
import androidx.activity.OnBackPressedCallback
import io.github.imrkhn03.cathode.stick.media.PlayerIntents
import io.github.imrkhn03.cathode.putio.PutIoPlayback
import io.github.imrkhn03.cathode.putio.PutIoException
import androidx.core.net.toUri
import android.annotation.SuppressLint
import io.github.imrkhn03.cathode.stick.core.albumAddressAllowed
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import io.github.imrkhn03.cathode.social.parseLrc
import io.github.imrkhn03.cathode.stick.core.PLAYBACK_SPEEDS
import io.github.imrkhn03.cathode.stick.core.SEEK_TAP_MS
import io.github.imrkhn03.cathode.stick.core.holdSeekMs
import io.github.imrkhn03.cathode.stick.core.lrcSibling
import io.github.imrkhn03.cathode.stick.core.seekTarget
import io.github.imrkhn03.cathode.stick.stick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Plays what a remote sends: films and shows from the phone, a NAS or a link, and music with its lyrics. */
class PlayerActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private val ui = PlayerUi()
    private var key: String = ""
    private var seekFrom: Long? = null
    private var hideJob: Job? = null
    private var ticker: Job? = null
    private var nextJob: Job? = null
    private var next: PutIoPlayback? = null

    /**
     * Back first closes the Up next card, then the controls, and only then the player. It is a back callback
     * rather than a key, because Android 16 delivers Back to callbacks and no longer as a key event.
     */
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (ui.upNext != null) cancelNext() else hideChrome()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        player = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(SEEK_TAP_MS)
            .setSeekForwardIncrementMs(SEEK_TAP_MS)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.addListener(listener)
        session = MediaSession.Builder(this, player).build()
        onBackPressedDispatcher.addCallback(this, back)
        lifecycleScope.launch {
            snapshotFlow { ui.error == null && (ui.upNext != null || ui.chrome) }.collect { back.isEnabled = it }
        }
        play(intent)
        setContent {
            PlayerScreen(
                player = player,
                ui = ui,
                actions = PlayerActions(
                    playPause = ::togglePlay,
                    seekBy = { by -> seekTo(seekTarget(player.currentPosition, by, duration())) },
                    startOver = {
                        seekTo(0)
                        ui.resumedAt = null
                    },
                    captions = ::toggleCaptions,
                    speed = ::nextSpeed,
                    showChrome = ::showChrome,
                    seekPreview = ::onBarKey,
                    close = ::finish,
                    playNext = { next?.let(::playNext) },
                    cancelNext = ::cancelNext,
                ),
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        remember()
        play(intent)
    }

    override fun onStart() {
        super.onStart()
        ticker = lifecycleScope.launch {
            while (isActive) {
                ui.positionMs = seekFrom?.let { ui.previewMs } ?: player.currentPosition
                ui.bufferedMs = player.bufferedPosition
                ui.durationMs = duration()
                delay(TICK_MS)
            }
        }
    }

    override fun onStop() {
        ticker?.cancel()
        remember()
        if (!ui.audioOnly) player.pause()
        super.onStop()
    }

    override fun onDestroy() {
        stick.features.playerListening.value = false
        session?.release()
        player.release()
        super.onDestroy()
    }

    @SuppressLint("RestrictedApi") // Activity.dispatchKeyEvent is public; androidx marks only its own override.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (handled(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun handled(event: KeyEvent): Boolean {
        if (ui.error != null) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        if (ui.chrome) {
            if (down) scheduleHide()
            return false
        }
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (!down) {
                    togglePlay()
                    showChrome()
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> onBarKey(event)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (!down) showChrome()
                true
            }
            else -> false
        }
    }

    /**
     * Left and right seek. A tap moves ten seconds; a held key travels faster the longer it is held, and the
     * picture jumps only when the key comes up, so holding never stutters through every frame on the way.
     */
    private fun onBarKey(event: KeyEvent): Boolean {
        val sign = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return false
        }
        val held = event.eventTime - event.downTime
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                val from = seekFrom ?: player.currentPosition.also { seekFrom = it }
                val travel = maxOf(SEEK_TAP_MS, holdSeekMs(0, held))
                ui.previewMs = seekTarget(from, sign * travel, duration())
                ui.positionMs = ui.previewMs
                ui.seeking = true
            }
            KeyEvent.ACTION_UP -> {
                seekFrom?.let { seekTo(ui.previewMs) }
                seekFrom = null
                ui.seeking = false
            }
        }
        if (!ui.chrome) ui.peek = true
        scheduleHide()
        return true
    }

    private fun play(intent: Intent) {
        val uri = intent.data ?: return finishWithError("Nothing to play was sent.")
        val web = uri.scheme == "http" || uri.scheme == "https"
        if (web && !albumAddressAllowed(uri.toString())) return finishWithError("Only secure (https) links, or ones on the home network, can be played.")
        cancelNext()
        key = intent.getStringExtra(PlayerIntents.KEY) ?: uri.toString()
        val startAt = intent.getLongExtra(PlayerIntents.START_MS, -1L).takeIf { it > 0 }
        val given = intent.getStringExtra(Intent.EXTRA_TITLE)
        val title = given ?: uri.lastPathSegment?.substringBeforeLast('.')
        ui.reset(title)
        showChrome()
        val mime = intent.type
        lifecycleScope.launch {
            val subtitles = withContext(Dispatchers.IO) { sidecarSubtitles(uri) }
            val item = MediaItem.Builder()
                .setUri(uri)
                .setMimeType(mime)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(given).setSubtitle(sourceOf(key, uri)).build())
                .setSubtitleConfigurations(subtitles)
                .build()
            player.setMediaItem(item)
            val resume = startAt ?: stick.features.resumes.positionOf(key)
            if (resume != null) {
                player.seekTo(resume)
                ui.resumedAt = resume
            }
            player.prepare()
            player.play()
        }
        loadLyrics(uri)
    }

    /**
     * Subtitle files saved beside the film under the same name. They are looked for before playback starts,
     * because a subtitle that fails to load would stop the film with it.
     */
    private fun sidecarSubtitles(uri: Uri): List<MediaItem.SubtitleConfiguration> {
        if (!hasSiblings(uri)) return emptyList()
        val address = uri.toString()
        val dot = address.substringBefore('?').lastIndexOf('.')
        if (dot <= address.lastIndexOf('/')) return emptyList()
        return SIDECARS.mapNotNull { (extension, mime) ->
            val sibling = address.substring(0, dot + 1) + extension
            val present = when (uri.scheme) {
                "file" -> sibling.toUri().path?.let { File(it).isFile } == true
                "http", "https" -> albumAddressAllowed(sibling) && answers(sibling)
                else -> false
            }
            if (!present) return@mapNotNull null
            MediaItem.SubtitleConfiguration.Builder(sibling.toUri())
                .setMimeType(mime)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }
    }

    private fun answers(url: String): Boolean {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "HEAD"
            connection.connectTimeout = SIDECAR_TIMEOUT_MS
            connection.readTimeout = SIDECAR_TIMEOUT_MS
            connection.responseCode == HttpURLConnection.HTTP_OK
        } catch (_: IOException) {
            false
        } finally {
            connection.disconnect()
        }
    }

    private fun loadLyrics(uri: Uri) {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { lyricsText(uri) } ?: return@launch
            ui.lyrics = parseLrc(text).takeIf { it.lines.isNotEmpty() }
        }
    }

    /**
     * A signed or tokened address, such as a put.io stream, loses its token when the extension is swapped,
     * so only plain addresses have files beside them worth asking for.
     */
    private fun hasSiblings(uri: Uri): Boolean = uri.query == null

    private fun lyricsText(uri: Uri): String? = if (!hasSiblings(uri)) null else try {
        when (uri.scheme) {
            "file" -> uri.path?.let { File(lrcSibling(it)) }?.takeIf { it.isFile && it.length() < MAX_LYRICS_BYTES }?.readText()
            "https", "http" -> lrcSibling(uri.toString()).takeIf(::albumAddressAllowed)?.let(::fetchSmall)
            else -> null
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun readAtMost(input: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() < limit) {
            val read = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun fetchSmall(url: String): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = NET_TIMEOUT_MS
            connection.readTimeout = NET_TIMEOUT_MS
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val bytes = connection.inputStream.use { readAtMost(it, MAX_LYRICS_BYTES + 1) }
            if (bytes.size > MAX_LYRICS_BYTES) null else bytes.decodeToString()
        } finally {
            connection.disconnect()
        }
    }

    private fun togglePlay() {
        when {
            player.playbackState == Player.STATE_ENDED -> {
                player.seekTo(0)
                player.play()
            }
            player.isPlaying -> player.pause()
            else -> player.play()
        }
    }

    private fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
        ui.positionMs = positionMs
    }

    private fun toggleCaptions() {
        val on = !ui.captionsOn
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on)
            .build()
        ui.captionsOn = on
        if (!on) ui.cues = ""
    }

    private fun nextSpeed() {
        val now = PLAYBACK_SPEEDS.indexOfFirst { it == player.playbackParameters.speed }.coerceAtLeast(0)
        val next = PLAYBACK_SPEEDS[(now + 1) % PLAYBACK_SPEEDS.size]
        player.setPlaybackSpeed(next)
        ui.speed = next
    }

    private fun showChrome() {
        ui.chrome = true
        ui.peek = false
        scheduleHide()
    }

    private fun hideChrome() {
        ui.chrome = false
        hideJob?.cancel()
    }

    private fun scheduleHide() {
        hideJob?.cancel()
        hideJob = lifecycleScope.launch {
            delay(CHROME_MS)
            if (player.isPlaying && !ui.seeking) {
                ui.chrome = false
                ui.peek = false
            }
        }
    }

    /** Saved on the stick's scope, which outlives this screen, so leaving the player still reaches put.io. */
    private fun remember() {
        if (key.isEmpty() || ui.error != null) return
        val duration = duration()
        val position = player.currentPosition
        val watching = key
        stick.scope.launch(Dispatchers.IO) { stick.features.watched(watching, position, duration) }
    }

    /** Looks for what comes after [key], such as the next episode on put.io, and counts down to it. */
    private fun offerNext(finished: String) {
        nextJob?.cancel()
        nextJob = lifecycleScope.launch {
            val coming = try {
                stick.features.putIo.upNext(finished)
            } catch (_: PutIoException) {
                null
            } ?: return@launch
            next = coming
            for (left in UP_NEXT_SECONDS downTo 1) {
                ui.upNext = UpNext(coming.title, left)
                delay(1_000)
            }
            playNext(coming)
        }
    }

    private fun playNext(coming: PutIoPlayback) {
        play(
            Intent()
                .setDataAndType(coming.url.toUri(), coming.mime)
                .putExtra(Intent.EXTRA_TITLE, coming.title)
                .putExtra(PlayerIntents.KEY, coming.key)
                .apply { coming.startMs?.let { putExtra(PlayerIntents.START_MS, it) } },
        )
    }

    private fun cancelNext() {
        nextJob?.cancel()
        nextJob = null
        next = null
        ui.upNext = null
    }

    private fun duration(): Long? = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }

    private fun finishWithError(message: String) {
        ui.error = message
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            ui.playing = isPlaying
            if (isPlaying) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                scheduleHide()
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                ui.chrome = true
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            ui.buffering = playbackState == Player.STATE_BUFFERING
            if (playbackState == Player.STATE_ENDED) {
                val finished = key
                val length = duration()
                stick.scope.launch(Dispatchers.IO) { stick.features.watched(finished, length ?: 0, length) }
                ui.chrome = true
                offerNext(finished)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            ui.error = when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                -> "The TV could not reach where this is kept. Check the Wi-Fi and try again."
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                -> "This file is not there any more."
                PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> "Only secure (https) links can be played."
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                -> "This phone cannot play this kind of file."
                PlaybackException.ERROR_CODE_DRM_UNSPECIFIED,
                PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED,
                -> "This is protected and can only play in its own app."
                else -> "This could not be played."
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val video = tracks.containsType(C.TRACK_TYPE_VIDEO)
            ui.audioOnly = !video && tracks.containsType(C.TRACK_TYPE_AUDIO)
            ui.hasCaptions = tracks.containsType(C.TRACK_TYPE_TEXT)
            stick.features.playerListening.value = ui.audioOnly
        }

        override fun onCues(cueGroup: CueGroup) {
            ui.cues = if (ui.captionsOn) cueGroup.cues.mapNotNull { it.text?.toString() }.joinToString("\n") else ""
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() }?.let { ui.title = it }
            ui.artist = mediaMetadata.artist?.toString() ?: mediaMetadata.albumArtist?.toString()
            ui.artwork = mediaMetadata.artworkData?.let { data ->
                BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
            }
        }
    }

    private companion object {
        const val TICK_MS = 250L
        const val CHROME_MS = 4_000L
        const val NET_TIMEOUT_MS = 8_000
        const val SIDECAR_TIMEOUT_MS = 2_000
        const val UP_NEXT_SECONDS = 10
        const val MAX_LYRICS_BYTES = 256 * 1024
        val SIDECARS = listOf("srt" to MimeTypes.APPLICATION_SUBRIP, "vtt" to MimeTypes.TEXT_VTT)
    }
}

/** Where something comes from, for the line under its title on remotes and lock screens. */
private fun sourceOf(key: String, uri: Uri): String? = when {
    key.startsWith("live:") -> "Live TV · channel ${key.removePrefix("live:")}"
    key.startsWith("putio:") || uri.scheme == "putio" -> "put.io"
    uri.scheme == "http" || uri.scheme == "https" -> uri.host?.removePrefix("www.")
    else -> null
}
