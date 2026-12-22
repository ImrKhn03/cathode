package io.github.imrkhn03.cathode.tv.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.YouTubeRoute
import kotlinx.coroutines.launch

@Composable
internal fun PlaybackPage(stick: StickRuntime) {
    val prefs by remember { stick.settings.prefs }.collectAsState(null)
    val scope = rememberCoroutineScope()
    val current = prefs ?: return
    Heading("YouTube")
    ChoiceRow(
        "Open YouTube as",
        listOf("TV page", "Phone app"),
        selected = current.youtube.ordinal,
        detail = when (current.youtube) {
            YouTubeRoute.TV_PAGE -> "Built for the remote, and phones can cast to it with a TV code"
            YouTubeRoute.APP -> "The phone app, with the cursor for anything the D-pad cannot reach"
        },
    ) { scope.launch { stick.settings.setYouTube(YouTubeRoute.entries[it]) } }
    Notice("Links sent from a phone open the same way. Sign in on the TV page by visiting yt.be/activate on your phone.")
    Heading("Built-in player")
    Notice("Films, music and pictures sent from a phone play here. It remembers where you stopped, reads .srt and .vtt subtitles next to the file, and shows lyrics from a matching .lrc file.")
}
