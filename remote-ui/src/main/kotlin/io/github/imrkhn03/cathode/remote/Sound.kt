package io.github.imrkhn03.cathode.remote

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.remote.client.ListenStatus
import io.github.imrkhn03.cathode.remote.client.listenStatus
import kotlinx.coroutines.launch

/** The TV's sound in this phone's headphones, subtitles for whatever is playing, and karaoke. */
@Composable
internal fun Sound(runtime: RemoteRuntime, tv: Tv) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sound = runtime.sound
    val listening by sound.listening.collectAsStateWithLifecycle()
    val singing by sound.singing.collectAsStateWithLifecycle()
    var status by remember { mutableStateOf<ListenStatus?>(null) }
    LaunchedEffect(tv, listening, singing) { status = tv.read("listen", "status")?.let(::listenStatus) }

    fun sing() {
        scope.launch { sound.sing()?.let(tv::say) }
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) sing() else tv.say("Karaoke needs this phone's microphone")
    }

    SwitchRow(
        "Listen on this phone",
        checked = listening,
        detail = "The TV goes quiet and its sound plays here, for headphones. It carries on with the screen off.",
    ) { on ->
        scope.launch { if (on) sound.listen()?.let(tv::say) else sound.stopListening() }
    }
    SwitchRow(
        "Live subtitles",
        checked = status?.captions == true,
        detail = status?.captionsProblem ?: "What is said on the TV, written on its screen as it is said",
    ) { on ->
        scope.launch { tv.call("listen", "captions", "on" to on)?.let(::listenStatus)?.let { status = it } }
    }
    SectionTitle("Karaoke")
    if (singing) {
        Notice("Your microphone is live on the TV's speakers.")
        OutlinedButton(onClick = { scope.launch { sound.stopSinging() } }) { Text("Put the microphone down") }
    } else {
        Notice("Play a song on the TV, then sing into this phone. The lyrics show on the TV in time with the music.")
        Button(
            onClick = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    sing()
                } else {
                    microphone.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
        ) { Text("Sing along") }
    }
}
