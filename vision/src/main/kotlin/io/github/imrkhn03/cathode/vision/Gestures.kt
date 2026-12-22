package io.github.imrkhn03.cathode.vision

import kotlin.math.abs

enum class HandShape { OPEN_PALM, FIST, POINTING, OTHER }

/** The way a swipe went as the people watching see it, not as the camera does. */
enum class SwipeDirection { LEFT, RIGHT }

sealed interface GestureEvent {
    data object PlayPause : GestureEvent

    data class Swipe(val direction: SwipeDirection) : GestureEvent

    /** Moves the cursor by a share of the screen, as the remote's touchpad does. */
    data class Pointer(val dx: Float, val dy: Float) : GestureEvent

    data object Click : GestureEvent
}

/** What the TV shows while a hand is up: how far a held palm is from pausing, and whether a pinch is steering. */
data class GestureState(val hand: Boolean = false, val holdProgress: Float = 0f, val pinching: Boolean = false)

/** One hand as the hand model saw it: its shape and its 21 landmarks in the picture, in MediaPipe's order. */
class HandSample(val shape: HandShape, val landmarks: List<Point>) {
    init {
        require(landmarks.size == HAND_LANDMARKS) { "A hand has $HAND_LANDMARKS landmarks" }
    }

    val wrist: Point get() = landmarks[WRIST]

    /** The middle of the hand, and how far it spreads across or down, whichever is more. */
    val centre: Point get() = Point((landmarks.minOf { it.x } + landmarks.maxOf { it.x }) / 2, (landmarks.minOf { it.y } + landmarks.maxOf { it.y }) / 2)

    val span: Float get() = maxOf(landmarks.maxOf { it.x } - landmarks.minOf { it.x }, landmarks.maxOf { it.y } - landmarks.minOf { it.y })

    /** Wrist to the base of the middle finger: the hand's own size, whatever its distance from the camera. */
    val palmSize: Float get() = maxOf(landmarks[WRIST].distanceTo(landmarks[MIDDLE_BASE]), MIN_PALM)

    val pinchPoint: Point get() = midpoint(landmarks[THUMB_TIP], landmarks[INDEX_TIP])

    val pinched: Boolean get() = landmarks[THUMB_TIP].distanceTo(landmarks[INDEX_TIP]) < PINCH_SHARE * palmSize

    companion object {
        const val HAND_LANDMARKS = 21
        private const val WRIST = 0
        private const val THUMB_TIP = 4
        private const val INDEX_TIP = 8
        private const val MIDDLE_BASE = 9
        private const val PINCH_SHARE = 0.3f
        private const val MIN_PALM = 0.01f
    }
}

/**
 * Turns hands seen over time into TV commands. Holding an open palm still plays or pauses, a sideways sweep
 * of the hand skips, and a pinch steers the cursor, with a quick pinch as a click. [mirrored] says whether
 * the camera's picture is already flipped the way a mirror is; a front camera's raw frames are not.
 *
 * Distances are counted in palm lengths of the hand itself, so a gesture is the same size near the camera and
 * far from it. A hand moving one palm length carries the cursor [screensPerPalm] of the screen's width.
 *
 * After a sweep the hand travels back the way it came, which looks exactly like a sweep the other way, so that
 * direction is ignored for [returnMs].
 */
class GestureReader(
    private val mirrored: Boolean = false,
    private val holdMs: Long = 700,
    private val cooldownMs: Long = 1_500,
    private val swipeWindowMs: Long = 700,
    private val swipeQuietMs: Long = 1_000,
    private val returnMs: Long = 2_500,
    private val swipePalms: Float = 1.6f,
    private val screensPerPalm: Float = 0.18f,
) {
    var state = GestureState()
        private set

    /** The viewer's own choice of cursor speed: 1 is one palm for [screensPerPalm]. */
    var pointerSpeed = 1f

    /** Whether a held palm plays or pauses and a sweep skips. */
    var palmGestures = true

    /** Whether a pinch steers the cursor and a quick pinch clicks. */
    var pointing = true

    private var holdStart: Long? = null
    private var holdAnchor: Point? = null
    private var held = false
    private var quietUntil = 0L
    /** The sweep the last [read] took for the hand coming back, for telling why a sweep did nothing. */
    var ignoredReturn: SwipeDirection? = null
        private set

    private var lastSweep: SwipeDirection? = null
    private var returnUntil = 0L
    private val track = ArrayDeque<Pair<Long, Point>>()
    private var pinchStart: Long? = null
    private var pinchLast: Point? = null
    private var pinchTravel = 0f
    private val steady = SteadyPoint()
    private var lastSeen = Long.MIN_VALUE

    fun read(timeMs: Long, hand: HandSample?): List<GestureEvent> {
        ignoredReturn = null
        if (hand == null) {
            if (timeMs - lastSeen > LOST_MS) forget()
            state = state.copy(hand = false, holdProgress = 0f, pinching = false)
            return emptyList()
        }
        lastSeen = timeMs
        if (pointing && hand.pinched) return steer(timeMs, hand)
        val events = mutableListOf<GestureEvent>()
        releasePinch(timeMs)?.let(events::add)
        if (!palmGestures) {
            state = GestureState(hand = true)
            return events
        }
        swipe(timeMs, hand)?.let(events::add)
        if (events.none { it is GestureEvent.Swipe }) hold(timeMs, hand)?.let(events::add)
        return events
    }

    private fun steer(timeMs: Long, hand: HandSample): List<GestureEvent> {
        resetHold()
        track.clear()
        val last = pinchLast
        state = GestureState(hand = true, pinching = true)
        if (last == null || pinchStart == null) {
            steady.reset()
            pinchLast = steady.steady(timeMs, hand.pinchPoint, hand.palmSize)
            pinchStart = timeMs
            pinchTravel = 0f
            return emptyList()
        }
        val point = steady.steady(timeMs, hand.pinchPoint, hand.palmSize)
        val away = (point - last) * (1f / hand.palmSize)
        val distance = away.distanceTo(Point(0f, 0f))
        if (distance <= SLACK_PALMS) return emptyList()
        val moved = away * ((distance - SLACK_PALMS) / distance)
        pinchLast = last + moved * hand.palmSize
        pinchTravel += distance - SLACK_PALMS
        val across = if (mirrored) moved.x else -moved.x
        val gain = screensPerPalm * pointerSpeed
        return listOf(GestureEvent.Pointer(across * gain, moved.y * gain))
    }

    private fun releasePinch(timeMs: Long): GestureEvent? {
        val started = pinchStart ?: return null
        pinchStart = null
        pinchLast = null
        return GestureEvent.Click.takeIf { timeMs - started <= CLICK_MS && pinchTravel < CLICK_TRAVEL_PALMS }
    }

    private fun swipe(timeMs: Long, hand: HandSample): GestureEvent? {
        track.addLast(timeMs to hand.wrist)
        while (track.isNotEmpty() && timeMs - track.first().first > swipeWindowMs) track.removeFirst()
        if (timeMs < quietUntil || track.size < 2) return null
        val travel = track.last().second - track.first().second
        if (abs(travel.x) < swipePalms * hand.palmSize || abs(travel.x) < 2 * abs(travel.y)) return null
        val towardViewersRight = if (mirrored) travel.x > 0 else travel.x < 0
        val direction = if (towardViewersRight) SwipeDirection.RIGHT else SwipeDirection.LEFT
        track.clear()
        resetHold()
        state = GestureState(hand = true)
        if (direction != lastSweep && timeMs < returnUntil) {
            ignoredReturn = direction
            return null
        }
        quietUntil = timeMs + swipeQuietMs
        lastSweep = direction
        returnUntil = timeMs + returnMs
        return GestureEvent.Swipe(direction)
    }

    private fun hold(timeMs: Long, hand: HandSample): GestureEvent? {
        if (hand.shape != HandShape.OPEN_PALM) {
            resetHold()
            state = GestureState(hand = true)
            return null
        }
        val anchor = holdAnchor
        if (holdStart == null || anchor == null || hand.wrist.distanceTo(anchor) > HOLD_DRIFT_PALMS * hand.palmSize) {
            holdStart = timeMs
            holdAnchor = hand.wrist
        }
        val progress = ((timeMs - checkNotNull(holdStart)).toFloat() / holdMs).coerceIn(0f, 1f)
        state = GestureState(hand = true, holdProgress = if (held) 0f else progress)
        if (held || progress < 1f || timeMs < quietUntil) return null
        held = true
        quietUntil = timeMs + cooldownMs
        return GestureEvent.PlayPause
    }

    private fun resetHold() {
        holdStart = null
        holdAnchor = null
        held = false
    }

    private fun forget() {
        resetHold()
        track.clear()
        pinchStart = null
        pinchLast = null
    }

    private companion object {

        /** A hand crossing the body goes unseen for a few frames; the gesture it was making is kept this long. */
        const val LOST_MS = 600L
        const val CLICK_MS = 400L
        const val CLICK_TRAVEL_PALMS = 0.5f
        const val HOLD_DRIFT_PALMS = 0.8f

        /**
         * The cursor trails the hand by this much, like a weight on a short string: a wobble inside the slack
         * moves nothing, and a hand that keeps going pulls the cursor along without losing any of its travel.
         */
        const val SLACK_PALMS = 0.03f
    }
}
