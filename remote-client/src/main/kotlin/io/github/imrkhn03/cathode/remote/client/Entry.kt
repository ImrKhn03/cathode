package io.github.imrkhn03.cathode.remote.client

const val MIN_PIN_LENGTH = 4
const val MAX_PIN_LENGTH = 8

sealed interface PinProblem {
    data object Required : PinProblem
    data class Wrong(val attemptsLeft: Int?) : PinProblem
    data class Locked(val untilMs: Long?) : PinProblem
}

/** The digits typed so far on a PIN pad, and what the TV said about the last try. */
data class PinEntry(val digits: String = "", val problem: PinProblem? = null) {
    val ready: Boolean get() = digits.length >= MIN_PIN_LENGTH

    fun typed(digit: Char): PinEntry = when {
        !digit.isAsciiDigit() || digits.length >= MAX_PIN_LENGTH -> this
        else -> PinEntry(digits + digit)
    }

    fun erased(): PinEntry = copy(digits = digits.dropLast(1))

    /** A refused PIN is wiped so the next try starts clean. */
    fun refused(problem: PinProblem): PinEntry = PinEntry(problem = problem)

    fun lockedAt(nowMs: Long): Boolean = (problem as? PinProblem.Locked)?.untilMs?.let { nowMs < it } ?: false

    companion object {
        /** The answer `profiles.switch` gives when it does not switch. */
        fun problemFor(reason: String?, attemptsLeft: Int?, lockedUntilMs: Long?): PinProblem = when (reason) {
            "wrongPin" -> PinProblem.Wrong(attemptsLeft)
            "locked" -> PinProblem.Locked(lockedUntilMs)
            else -> PinProblem.Required
        }
    }
}

/** Channel digits typed on the number pad. A channel runs from 1 to 9999, so a leading zero is dropped. */
data class ChannelEntry(val digits: String = "") {
    val number: Int? get() = digits.toIntOrNull()?.takeIf { it in 1..MAX_CHANNEL }

    val full: Boolean get() = digits.length == MAX_DIGITS

    fun typed(digit: Char): ChannelEntry = when {
        !digit.isAsciiDigit() || full -> this
        digits.isEmpty() && digit == '0' -> this
        else -> ChannelEntry(digits + digit)
    }

    fun erased(): ChannelEntry = ChannelEntry(digits.dropLast(1))

    private companion object {
        const val MAX_CHANNEL = 9999
        const val MAX_DIGITS = 4
    }
}

private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
