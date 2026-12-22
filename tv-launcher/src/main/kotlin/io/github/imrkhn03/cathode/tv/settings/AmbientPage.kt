package io.github.imrkhn03.cathode.tv.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import io.github.imrkhn03.cathode.automation.IdleSettings
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.AmbientSettings
import io.github.imrkhn03.cathode.stick.core.AmbientSource
import io.github.imrkhn03.cathode.stick.core.ClockFace
import io.github.imrkhn03.cathode.stick.core.Place
import io.github.imrkhn03.cathode.tv.settings.system.Problem
import kotlinx.coroutines.launch

@Composable
internal fun AmbientPage(stick: StickRuntime) {
    val stored = stick.features.ambientSettings
    val settings by stored.value.collectAsState()
    val idle by stick.features.idleSettings.value.collectAsState()
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var places by remember { mutableStateOf<List<Place>?>(null) }
    var album by remember { mutableStateOf(settings.webAlbumUrl.orEmpty()) }
    val albums by produceState(emptyList<String>()) { value = stick.ambientFeed.albums() }
    val change: (AmbientSettings) -> Unit = { next ->
        problem = try {
            stored.set(next)
            null
        } catch (e: IllegalArgumentException) {
            e.message
        }
    }
    val changeIdle: (IdleSettings) -> Unit = { next ->
        problem = try {
            stick.features.idleSettings.set(next)
            null
        } catch (e: IllegalArgumentException) {
            e.message
        }
    }

    Problem(problem)
    ActionRow("Show it now", detail = "Any key on the remote brings you back") { stick.ambient.preview() }

    Heading("When")
    val ambientChoices = listOf(null, 2, 5, 10, 15, 30, 60)
    ChoiceRow(
        "Start after",
        ambientChoices.map { it?.let { minutes -> "$minutes min" } ?: "Never" },
        selected = ambientChoices.indexOf(idle.ambientAfterMinutes).coerceAtLeast(0),
        detail = "With nothing playing, or with music playing",
    ) { changeIdle(idle.copy(ambientAfterMinutes = ambientChoices[it])) }
    val standbyChoices = listOf(null, 30, 60, 120, 240)
    ChoiceRow(
        "Standby after",
        standbyChoices.map { it?.let { minutes -> if (minutes < 60) "$minutes min" else "${minutes / 60} h" } ?: "Never" },
        selected = standbyChoices.indexOf(idle.standbyAfterMinutes).coerceAtLeast(0),
        detail = "Music keeps playing; standby waits for it to end",
    ) { changeIdle(idle.copy(standbyAfterMinutes = standbyChoices[it])) }

    Heading("Pictures")
    for (source in AmbientSource.entries) {
        ToggleRow(
            when (source) {
                AmbientSource.SHADER -> "Moving light"
                AmbientSource.PHOTOS -> "Photos on this phone"
                AmbientSource.ART -> "Paintings"
                AmbientSource.WEB_ALBUM -> "Web or NAS album"
            },
            checked = source in settings.sources,
            detail = when (source) {
                AmbientSource.SHADER -> "Drawn by the phone, never the same twice"
                AmbientSource.PHOTOS -> settings.photoAlbum ?: "Every album"
                AmbientSource.ART -> "Public-domain works from the Art Institute of Chicago"
                AmbientSource.WEB_ALBUM -> settings.webAlbumUrl ?: "Add an address below first"
            },
        ) { on -> change(settings.copy(sources = if (on) settings.sources + source else settings.sources - source)) }
    }
    if (albums.isNotEmpty()) {
        ChoiceRow("Photo album", listOf("Every album") + albums, selected = albums.indexOf(settings.photoAlbum) + 1) {
            change(settings.copy(photoAlbum = if (it == 0) null else albums[it - 1]))
        }
    }
    val speeds = listOf(15, 30, 40, 60, 120, 300)
    ChoiceRow(
        "Change every",
        speeds.map { if (it < 60) "$it s" else "${it / 60} min" },
        selected = speeds.indexOf(settings.slideSeconds).coerceAtLeast(0),
    ) { change(settings.copy(slideSeconds = speeds[it])) }
    Notice("A web album is a link to a list of pictures or videos, or to a NAS folder page. Videos play without sound.")
    TextEntryRow(album, { album = it }, placeholder = "https://… or http://192.168.…", keyboard = KeyboardType.Uri) {
        val url = album.trim().ifEmpty { null }
        change(settings.copy(webAlbumUrl = url, sources = if (url == null) settings.sources - AmbientSource.WEB_ALBUM else settings.sources))
    }

    Heading("On top")
    ChoiceRow("Clock", listOf("Large", "Small", "Off"), selected = settings.clock.ordinal) {
        change(settings.copy(clock = ClockFace.entries[it]))
    }
    ToggleRow("Now playing", settings.nowPlaying, detail = "The song and its cover while music plays") {
        change(settings.copy(nowPlaying = it))
    }
    ToggleRow("Today's calendar", settings.agenda, detail = "Anyone in the room can read it") {
        change(settings.copy(agenda = it))
    }
    ToggleRow("Dim at night", settings.nightDimming, detail = "Uses the phone's light sensor to dim and warm the picture") {
        change(settings.copy(nightDimming = it))
    }

    Heading("Weather")
    settings.weather?.let { place ->
        ActionRow("Stop showing the weather", detail = place.name) { change(settings.copy(weather = null)) }
    }
    TextEntryRow(search, { search = it }, placeholder = "Search for your town") {
        scope.launch { places = stick.ambientFeed.places(search) }
    }
    places?.let { found ->
        if (found.isEmpty()) Notice("No place by that name.")
        for (place in found) {
            ActionRow(place.name, selected = settings.weather == place) {
                change(settings.copy(weather = place))
                places = null
                search = ""
            }
        }
    }
    Notice("The town's position goes to Open-Meteo to fetch the forecast. Nothing else is sent.")
}
