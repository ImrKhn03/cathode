package io.github.imrkhn03.cathode.social

enum class DeskState { TV, DESK }

enum class DeskStep {
    PAUSE_PLAYBACK,
    REMEMBER_TV_APP,
    RELEASE_HOME_SCREEN,
    CLEAR_DISPLAY_OVERRIDE,
    START_DEX,
    STOP_DEX,
    APPLY_DISPLAY_OVERRIDE,
    TAKE_HOME_SCREEN,
    RESUME_TV_APP,
}

data class DeskSwitch(val state: DeskState, val steps: List<DeskStep>)

/**
 * The steps to carry out in order. Coming back undoes going out in reverse, so the display is right
 * before the TV launcher draws on it.
 */
fun DeskState.switchTo(target: DeskState): DeskSwitch = DeskSwitch(
    state = target,
    steps = when {
        this == target -> emptyList()
        target == DeskState.DESK -> listOf(
            DeskStep.PAUSE_PLAYBACK,
            DeskStep.REMEMBER_TV_APP,
            DeskStep.RELEASE_HOME_SCREEN,
            DeskStep.CLEAR_DISPLAY_OVERRIDE,
            DeskStep.START_DEX,
        )
        else -> listOf(
            DeskStep.STOP_DEX,
            DeskStep.APPLY_DISPLAY_OVERRIDE,
            DeskStep.TAKE_HOME_SCREEN,
            DeskStep.RESUME_TV_APP,
        )
    },
)
