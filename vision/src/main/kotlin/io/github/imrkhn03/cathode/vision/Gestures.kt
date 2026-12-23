package io.github.imrkhn03.cathode.vision

import java.util.Locale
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

    /** Thumb tip to index tip, in palm lengths: small when the fingers pinch. */
    val pinchGap: Float get() = landmarks[THUMB_TIP].distanceTo(landmarks[INDEX_TIP]) / palmSize

    companion object {
        const val HAND_LANDMARKS = 21
        private const val WRIST = 0
        private const val THUMB_TIP = 4
        private const val INDEX_TIP = 8
        private const val MIDDLE_BASE = 9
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
 * Only a deliberate movement counts. A sweep and a click both start from a hand held still for [restMs], so a
 * hand passing through the picture, reaching for something or dropping to a lap does nothing. After a sweep
 * the hand travels back the way it came, which looks exactly like a sweep the other way: that direction is
 * ignored until the hand is back where the sweep began, is lowered, or [returnMs] have passed. One raised palm
 * plays or pauses once; it has to go away for a moment before it can do so again.
 */
class GestureReader(
    private val mirrored: Boolean = false,
    private val holdMs: Long = 700,
    private val cooldownMs: Long = 1_500,
    private val swipeWindowMs: Long = 700,
    private val swipeQuietMs: Long = 1_000,
    private val returnMs: Long = 6_000,
    private val restMs: Long = 200,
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

    /** The sweep the last [read] took for the hand coming back, for telling why a sweep did nothing. */
    var ignoredReturn: SwipeDirection? = null
        private set

    /** How the sweep the last [read] reported was made, for telling a meant sweep from a misread one. */
    var sweepDetail: String? = null
        private set

    private class Seen(val timeMs: Long, val wrist: Point, val palm: Float, val shape: HandShape)

    private class Sweep(val direction: SwipeDirection, val from: Point, val until: Long)

    private var handId = 0
    private var lastSeen = Long.MIN_VALUE
    private var quietUntil = 0L

    private var holdStart: Long? = null
    private var holdAnchor: Point? = null
    private var held = false
    private var palmGoneSince: Long? = null

    private val track = ArrayDeque<Seen>()
    private var lastSweep: Sweep? = null

    private var pinching = false
    private var pinchStart: Long? = null
    private var pinchLast: Point? = null
    private var pinchTravel = 0f
    private var pinchFromRest = false
    private val steady = SteadyPoint()
    private var restAnchor: Point? = null
    private var restSince = 0L
    private var restSeen = 0L

    /** [handId] names the hand being read; when the camera moves to another hand, nothing carries over. */
    fun read(timeMs: Long, hand: HandSample?, handId: Int = 0): List<GestureEvent> {
        ignoredReturn = null
        sweepDetail = null
        if (hand == null) {
            if (timeMs - lastSeen > LOST_MS) forget()
            state = state.copy(hand = false, holdProgress = 0f, pinching = false)
            return emptyList()
        }
        if (handId != this.handId) {
            forget()
            this.handId = handId
        }
        lastSeen = timeMs
        pinching = pointing && hand.pinchGap < if (pinching) RELEASE_SHARE else PINCH_SHARE
        if (pinching) return steer(timeMs, hand)
        val events = mutableListOf<GestureEvent>()
        releasePinch(timeMs, hand)?.let(events::add)
        rest(timeMs, hand)
        if (!palmGestures) {
            state = GestureState(hand = true)
            return events
        }
        swipe(timeMs, hand)?.let(events::add)
        if (events.none { it is GestureEvent.Swipe }) hold(timeMs, hand)?.let(events::add)
        return events
    }

    private fun steer(timeMs: Long, hand: HandSample): List<GestureEvent> {
        palmGone(timeMs)
        track.clear()
        val last = pinchLast
        state = GestureState(hand = true, pinching = true)
        if (last == null || pinchStart == null) {
            steady.reset()
            pinchLast = steady.steady(timeMs, hand.pinchPoint, hand.palmSize)
            pinchStart = timeMs
            pinchTravel = 0f
            pinchFromRest = restSeen - restSince >= restMs && nearRest(hand)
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

    private fun releasePinch(timeMs: Long, hand: HandSample): GestureEvent? {
        val started = pinchStart ?: return null
        pinchStart = null
        pinchLast = null
        val inPlace = pinchFromRest && pinchTravel < CLICK_TRAVEL_PALMS && nearRest(hand)
        restAnchor = null
        return GestureEvent.Click.takeIf { inPlace && timeMs - started <= CLICK_MS }
    }

    /** Follows how long the open hand has stayed in one place, which is what makes a pinch there a click. */
    private fun rest(timeMs: Long, hand: HandSample) {
        if (restAnchor == null || !nearRest(hand)) {
            restAnchor = hand.wrist
            restSince = timeMs
        }
        restSeen = timeMs
    }

    private fun nearRest(hand: HandSample): Boolean =
        restAnchor?.let { hand.wrist.distanceTo(it) <= CLICK_REACH_PALMS * hand.palmSize } == true

    private fun swipe(timeMs: Long, hand: HandSample): GestureEvent? {
        track.addLast(Seen(timeMs, hand.wrist, hand.palmSize, hand.shape))
        while (timeMs - track.first().timeMs > swipeWindowMs + restMs + REST_SPARE_MS) track.removeFirst()
        lastSweep?.let { if (timeMs >= it.until || backAt(it.from)) lastSweep = null }
        if (timeMs < quietUntil) return null
        val from = sweepStart(timeMs, hand) ?: return null
        val travel = hand.wrist - from.wrist
        val towardViewersRight = if (mirrored) travel.x > 0 else travel.x < 0
        val direction = if (towardViewersRight) SwipeDirection.RIGHT else SwipeDirection.LEFT
        val looks = track.count { it.timeMs > from.timeMs }
        val detail = "%.1f palms across and %.1f down in %d ms over %d looks, from a resting %s to %s".format(
            Locale.ROOT, abs(travel.x) / hand.palmSize, travel.y / hand.palmSize, timeMs - from.timeMs, looks, from.shape, hand.shape,
        )
        track.clear()
        state = GestureState(hand = true)
        if (lastSweep?.direction?.let { it != direction } == true) {
            ignoredReturn = direction
            return null
        }
        quietUntil = timeMs + swipeQuietMs
        lastSweep = Sweep(direction, from.wrist, timeMs + returnMs)
        holdStart = null
        holdAnchor = null
        held = true
        sweepDetail = detail
        return GestureEvent.Swipe(direction)
    }

    /** The still moment the hand set off from, if it has since gone far and level enough to be a sweep. */
    private fun sweepStart(timeMs: Long, hand: HandSample): Seen? {
        for (index in track.lastIndex - 1 downTo 0) {
            val from = track[index]
            if (timeMs - from.timeMs > swipeWindowMs) return null
            val travel = hand.wrist - from.wrist
            val far = abs(travel.x) >= swipePalms * hand.palmSize && abs(travel.x) >= 2 * abs(travel.y)
            if (far && restedAt(index)) return from
        }
        return null
    }

    private fun restedAt(index: Int): Boolean {
        val at = track[index]
        for (before in index - 1 downTo 0) {
            val earlier = track[before]
            if (earlier.wrist.distanceTo(at.wrist) > REST_PALMS * at.palm) return false
            if (at.timeMs - earlier.timeMs >= restMs) return true
        }
        return false
    }

    /** Whether the hand has settled near [from], where its last sweep began. */
    private fun backAt(from: Point): Boolean {
        val now = track.last()
        return abs(now.wrist.x - from.x) <= BACK_PALMS * now.palm && restedAt(track.lastIndex)
    }

    private fun hold(timeMs: Long, hand: HandSample): GestureEvent? {
        if (hand.shape != HandShape.OPEN_PALM) {
            palmGone(timeMs)
            state = GestureState(hand = true)
            return null
        }
        palmGoneSince = null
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

    /** A palm that is not one for a single look is the camera misreading it; only a real break frees the next hold. */
    private fun palmGone(timeMs: Long) {
        val since = palmGoneSince ?: timeMs.also { palmGoneSince = it }
        holdStart = null
        holdAnchor = null
        if (timeMs - since >= REARM_MS) held = false
    }

    private fun forget() {
        holdStart = null
        holdAnchor = null
        held = false
        palmGoneSince = null
        track.clear()
        lastSweep = null
        pinching = false
        pinchStart = null
        pinchLast = null
        restAnchor = null
    }

    private companion object {

        /** A hand crossing the body goes unseen for a few frames; the gesture it was making is kept this long. */
        const val LOST_MS = 600L
        const val CLICK_MS = 400L
        const val CLICK_TRAVEL_PALMS = 0.5f
        const val CLICK_REACH_PALMS = 0.6f
        const val HOLD_DRIFT_PALMS = 0.8f
        const val REARM_MS = 500L
        const val REST_PALMS = 0.5f
        const val REST_SPARE_MS = 300L
        const val BACK_PALMS = 1f

        /** Fingers pinch when they close to this share of a palm, and only count as apart again well beyond it. */
        const val PINCH_SHARE = 0.3f
        const val RELEASE_SHARE = 0.45f

        /**
         * The cursor trails the hand by this much, like a weight on a short string: a wobble inside the slack
         * moves nothing, and a hand that keeps going pulls the cursor along without losing any of its travel.
         */
        const val SLACK_PALMS = 0.03f
    }
}
