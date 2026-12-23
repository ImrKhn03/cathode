package io.github.imrkhn03.cathode.tv.settings

import io.github.imrkhn03.cathode.vision.CameraSettings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.camera.ModelState
import io.github.imrkhn03.cathode.vision.CameraFacing
import kotlinx.coroutines.launch
import java.util.Locale

/** The phone's own camera and microphones: one switch over both, and each camera feature on its own. */
@Composable
internal fun CameraPage(stick: StickRuntime) {
    val camera = stick.features.camera
    val scope = rememberCoroutineScope()
    val sensors by stick.system.sensors.collectAsStateWithLifecycle()
    val settings by camera.settings.collectAsStateWithLifecycle()
    val status by camera.status.collectAsStateWithLifecycle()
    val models by camera.modelState.collectAsStateWithLifecycle()

    Heading("Now")
    when {
        !settings.anyOn -> Notice("The camera is shut. Nothing is recorded or kept.")
        !sensors -> Notice("The camera and microphones are switched off below.", CathodeColors.Amber)
        status.problem != null -> Notice(status.problem.orEmpty(), CathodeColors.Amber)
        models == ModelState.DOWNLOADING -> Notice("Fetching the on-device models, about 18 MB, once.", CathodeColors.Phosphor)
        status.running -> {
            Fact("People in view", "${status.people}")
            Fact("Looks a second", String.format(Locale.ROOT, "%.1f", status.framesPerSecond))
        }
        else -> Notice("Starting the camera…", CathodeColors.Phosphor)
    }

    Heading("Cameras and microphones")
    ToggleRow(
        "Allow the camera and microphones",
        sensors,
        detail = "Off, nothing on this phone may watch or listen to the room: no gestures, no presence, no wake word",
    ) { on -> scope.launch { stick.system.setSensors(on) } }
    Notice("A mark shows in the corner of the TV whenever the camera or a microphone is open.")

    Heading("Camera")
    ToggleRow(
        "Hand gestures",
        settings.gestures,
        detail = "Hold up an open palm to pause or play. To skip, raise your hand, hold it still a moment, then sweep right for next or left for previous",
    ) { camera.update(settings.copy(gestures = it)) }
    ToggleRow(
        "Point with a pinch",
        settings.pointing,
        detail = "Pinch thumb and finger and move your hand to steer a cursor. A quick pinch clicks",
    ) { camera.update(settings.copy(pointing = it)) }
    if (settings.pointing) {
        SliderRow(
            "Cursor speed",
            value = settings.cursorSpeed,
            range = CameraSettings.CURSOR_SPEEDS,
            valueText = listOf("Slowest", "Slow", "Normal", "Fast", "Fastest")[settings.cursorSpeed - 1],
            detail = "How far a pinched hand carries the cursor. Slower makes small things easier to point at",
        ) { camera.update(settings.copy(cursorSpeed = it)) }
    }
    ToggleRow(
        "Pause when everyone leaves",
        settings.awayPause,
        detail = "Picks up where you were when someone comes back within half an hour. " +
            if (settings.gestures) "Cross your arms in an X to switch this from the sofa" else "With hand gestures on, crossed arms switch this from the sofa",
    ) { on -> camera.update(settings.withAwayPause(on)) }
    if (settings.awayPause) {
        val wait = settings.rules.pauseAfterEmptyMinutes
        SliderRow(
            "Pause after an empty room",
            value = wait,
            range = 0..CameraSettings.MAX_PAUSE_MINUTES,
            valueText = if (wait == 0) "At once" else "$wait min",
        ) { camera.update(settings.copy(rules = settings.rules.copy(pauseAfterEmptyMinutes = it))) }
    }
    ToggleRow(
        "Wake when someone walks in",
        settings.presence && settings.rules.wakeOnEntry,
        detail = "Shows ambient mode, never what was last playing",
    ) { on -> camera.update(settings.copy(presence = on || settings.rules.pauseWhenAway, rules = settings.rules.copy(wakeOnEntry = on))) }
    if (settings.presence) {
        val minutes = settings.rules.standbyAfterEmptyMinutes
        SliderRow(
            "Standby after an empty room",
            value = minutes,
            range = 0..STANDBY_MAX_MINUTES,
            valueText = if (minutes == 0) "Never" else "$minutes min",
            step = STANDBY_STEP_MINUTES,
        ) { camera.update(settings.copy(rules = settings.rules.copy(standbyAfterEmptyMinutes = it))) }
    }
    ToggleRow(
        "Pause if someone dozes off",
        settings.doze,
        detail = "After two minutes of closed eyes, with a note of where it stopped",
    ) { camera.update(settings.copy(doze = it)) }
    ChoiceRow(
        "Camera",
        options = listOf("Screen side", "Back of the phone"),
        selected = if (settings.facing == CameraFacing.FRONT) 0 else 1,
        detail = "Whichever side of the phone faces the room",
    ) { camera.update(settings.copy(facing = if (it == 0) CameraFacing.FRONT else CameraFacing.BACK)) }

    Notice("Pictures are read on this phone and dropped at once. None are saved or sent anywhere.")
}

private const val STANDBY_MAX_MINUTES = 120
private const val STANDBY_STEP_MINUTES = 5
