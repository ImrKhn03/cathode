package io.github.imrkhn03.cathode.tv.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.stick.StickRuntime
import kotlinx.coroutines.launch
import java.io.IOException

@Composable
internal fun LiveTvPage(stick: StickRuntime) {
    val features = stick.features
    val guide by features.guide.state.collectAsState()
    val saved by features.playlistAddress.value.collectAsState()
    var address by remember(saved) { mutableStateOf(saved.orEmpty()) }
    var loading by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    fun load(from: String) {
        if (loading || from.isBlank()) return
        loading = true
        outcome = null
        stick.scope.launch {
            outcome = try {
                val parsed = features.importPlaylist(from)
                if (parsed.entries.isEmpty()) {
                    "No channels were found at that address" to false
                } else {
                    "Loaded ${channels(parsed.entries.size)}" + (if (parsed.skipped > 0) ", skipped ${parsed.skipped} that repeat or could not be read" else "") to true
                }
            } catch (e: IOException) {
                (e.message ?: "That address could not be read") to false
            }
            loading = false
        }
    }

    Heading("Channels")
    Fact("On this TV", if (guide.channels.isEmpty()) "None yet" else "${channels(guide.channels.size)}, ${guide.favouriteChannels.size} " + if (guide.favouriteChannels.size == 1) "favourite" else "favourites")
    Heading("Playlist address")
    Notice("The M3U or M3U8 address your TV provider gives you. https anywhere, or http on your home network.")
    TextEntryRow(address, { address = it.trim() }, "https://…/playlist.m3u", keyboard = KeyboardType.Uri) { load(address) }
    ActionRow(if (loading) "Loading…" else "Load channels", detail = "Replaces the channels with the ones at this address") { load(address) }
    if (saved != null) {
        ActionRow("Check for changes", detail = "Reads the same address again") { saved?.let(::load) }
    }
    outcome?.let { (text, good) -> Notice(text, if (good) CathodeColors.Phosphor else CathodeColors.Amber) }
    Heading("Watching")
    Notice("Channels open in the TV's own player. On the remote, the Live TV page has a number pad, and up and down change channel.")
}

private fun channels(count: Int): String = if (count == 1) "1 channel" else "$count channels"
