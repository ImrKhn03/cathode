package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.allows
import io.github.imrkhn03.cathode.pairing.permission
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.Reply

/** [onInput] hears every allowed command that a person made, so idle timers know someone is watching. */
class CommandHandler(
    private val device: StickDevice,
    features: List<Feature> = emptyList(),
    private val onInput: () -> Unit = {},
) {
    private val features = features.associateBy { it.name }

    suspend fun handle(caller: Caller, command: Command): Reply {
        val permission = when (command) {
            is Command.Call -> features[command.feature]?.permission(command.action)
                ?: return Reply.Error(ErrorCode.NOT_FOUND, "This TV has no ${command.feature}.${command.action}")
            else -> checkNotNull(command.permission())
        }
        if (!caller.role.allows(permission)) {
            return Reply.Error(ErrorCode.FORBIDDEN, "A ${caller.role.name.lowercase()} remote cannot do that")
        }
        if (command.isInput()) onInput()
        return when (command) {
            is Command.Key -> done(if (asleep(caller)) device.power(PowerAction.WAKE) else device.key(command.key, command.long))
            is Command.Text -> when {
                command.text.length > MAX_TEXT_LENGTH -> Reply.Error(ErrorCode.BAD_REQUEST, "Text is too long")
                else -> done(device.text(command.text))
            }
            is Command.Edit -> done(device.edit(command.action))
            is Command.Launch -> when {
                asleep(caller) && !device.power(PowerAction.WAKE) -> unavailable()
                device.launch(command.packageName) -> Reply.Ok
                else -> Reply.Error(ErrorCode.NOT_FOUND, "No app named ${command.packageName}")
            }
            is Command.Power -> done(device.power(command.action))
            Command.ListApps -> Reply.Apps(device.apps())
            is Command.AppIcon -> device.iconPngBase64(command.packageName)
                ?.let { Reply.Icon(command.packageName, it) }
                ?: Reply.Error(ErrorCode.NOT_FOUND, "No icon for ${command.packageName}")
            Command.GetStatus -> Reply.Status(device.status(caller.role))
            is Command.Pointer -> when {
                !command.dx.isFinite() || !command.dy.isFinite() -> badPoint()
                else -> done(device.pointer(command.dx.coerceIn(-1f, 1f), command.dy.coerceIn(-1f, 1f)))
            }
            is Command.Click -> done(device.click(command.long))
            is Command.Scroll -> when {
                !command.dx.isFinite() || !command.dy.isFinite() -> badPoint()
                else -> done(device.scroll(command.dx.coerceIn(-1f, 1f), command.dy.coerceIn(-1f, 1f)))
            }
            is Command.TapAt -> when {
                !onScreen(command.x, command.y) -> badPoint()
                else -> done(device.tapAt(command.x, command.y, command.long))
            }
            is Command.SwipeAt -> when {
                !onScreen(command.x1, command.y1) || !onScreen(command.x2, command.y2) -> badPoint()
                else -> done(
                    device.swipeAt(
                        command.x1,
                        command.y1,
                        command.x2,
                        command.y2,
                        command.durationMs.coerceIn(MIN_SWIPE_MS, MAX_SWIPE_MS),
                    ),
                )
            }
            is Command.Preview -> device.preview(command.maxWidth.coerceIn(MIN_PREVIEW_WIDTH, MAX_PREVIEW_WIDTH))
                ?: unavailable()
            is Command.Seek -> when {
                command.positionMs < 0 -> Reply.Error(ErrorCode.BAD_REQUEST, "A position cannot be negative")
                else -> done(device.seek(command.positionMs))
            }
            is Command.SeekBy -> done(device.seekBy(command.deltaMs))
            is Command.Speed -> when {
                command.rate.isFinite() && command.rate in MIN_SPEED..MAX_SPEED -> done(device.speed(command.rate))
                else -> Reply.Error(ErrorCode.BAD_REQUEST, "Speed must be between $MIN_SPEED and $MAX_SPEED")
            }
            is Command.Open -> when {
                !isOpenableUri(command.uri) -> Reply.Error(ErrorCode.BAD_REQUEST, "The TV will not open that kind of link")
                else -> done(device.open(command.uri, command.mime, command.title))
            }
            Command.GetNowPlaying -> Reply.Playing(device.currentNowPlaying())
            Command.Artwork -> device.artwork() ?: Reply.Error(ErrorCode.NOT_FOUND, "Nothing playing has artwork")
            is Command.Call -> try {
                Reply.Data(features.getValue(command.feature).call(caller, command.action, command.args))
            } catch (e: FeatureException) {
                Reply.Error(e.code, e.message.orEmpty())
            }
        }
    }

    /** Any key wakes a sleeping TV, as on a TV's own remote, instead of acting on what is behind the dark screen. */
    private fun asleep(caller: Caller): Boolean = !device.status(caller.role).screenOn

    private fun onScreen(x: Float, y: Float): Boolean = x in 0f..1f && y in 0f..1f

    private fun badPoint(): Reply = Reply.Error(ErrorCode.BAD_REQUEST, "That point is not on the screen")

    private fun done(handled: Boolean): Reply = if (handled) Reply.Ok else unavailable()

    private fun unavailable(): Reply = Reply.Error(ErrorCode.UNAVAILABLE, "The TV cannot do that right now")

    private companion object {
        const val MAX_TEXT_LENGTH = 4096
        const val MIN_SWIPE_MS = 30
        const val MAX_SWIPE_MS = 3000
        const val MIN_PREVIEW_WIDTH = 160
        const val MAX_PREVIEW_WIDTH = 1920
        const val MIN_SPEED = 0.25f
        const val MAX_SPEED = 4f
    }
}

/** Whether a person did this, as opposed to a remote asking how things stand. */
fun Command.isInput(): Boolean = when (this) {
    Command.ListApps, is Command.AppIcon, Command.GetStatus, is Command.Preview, Command.GetNowPlaying, Command.Artwork -> false
    else -> true
}
