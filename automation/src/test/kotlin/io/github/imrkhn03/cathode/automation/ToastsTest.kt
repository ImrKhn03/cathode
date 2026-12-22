package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.protocol.Command
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ToastsTest {
    private var playing = false

    private fun TestScope.queue() = ToastQueue(wallClock(), backgroundScope, playing = { playing }, repeatWindowMs = 30 * SECOND)

    private fun toast(id: String, priority: ToastPriority = ToastPriority.NORMAL, origin: ToastOrigin = ToastOrigin.APP) =
        Toast(id = id, title = id, priority = priority, origin = origin, durationMs = 5 * SECOND)

    @Test
    fun `a toast is on screen for its duration and then gone`() = runTest {
        val queue = queue()
        assertNull(queue.current.value)
        assertEquals(ToastOutcome.ACCEPTED, queue.post(toast("hello")))
        assertEquals("hello", queue.current.value?.id)
        advance(5 * SECOND - 1)
        assertEquals("hello", queue.current.value?.id)
        advance(1)
        assertNull(queue.current.value)
    }

    @Test
    fun `toasts take turns, each for its own duration`() = runTest {
        val queue = queue()
        queue.post(toast("first"))
        queue.post(toast("second").copy(durationMs = 2 * SECOND))
        queue.post(toast("third"))
        assertEquals("first", queue.current.value?.id)
        advance(5 * SECOND)
        assertEquals("second", queue.current.value?.id)
        advance(2 * SECOND)
        assertEquals("third", queue.current.value?.id)
        advance(5 * SECOND)
        assertNull(queue.current.value)
    }

    @Test
    fun `a more important toast waiting goes ahead of a lesser one`() = runTest {
        val queue = queue()
        queue.post(toast("showing"))
        queue.post(toast("low", ToastPriority.LOW))
        queue.post(toast("normal one"))
        queue.post(toast("normal two"))
        val order = (1..4).map {
            advance(5 * SECOND)
            queue.current.value?.id
        }
        assertEquals(listOf("normal one", "normal two", "low", null), order)
    }

    @Test
    fun `an urgent toast interrupts, and the interrupted one comes back for its full time`() = runTest {
        val queue = queue()
        queue.post(toast("news"))
        queue.post(toast("later"))
        advance(3 * SECOND)
        queue.post(toast("urgent", ToastPriority.URGENT))
        assertEquals("urgent", queue.current.value?.id)
        advance(5 * SECOND)
        assertEquals("news", queue.current.value?.id)
        advance(5 * SECOND - 1)
        assertEquals("news", queue.current.value?.id)
        advance(1)
        assertEquals("later", queue.current.value?.id)
    }

    @Test
    fun `an equally important toast waits its turn`() = runTest {
        val queue = queue()
        queue.post(toast("one", ToastPriority.URGENT))
        queue.post(toast("two", ToastPriority.URGENT))
        assertEquals("one", queue.current.value?.id)
    }

    @Test
    fun `the same toast is not shown twice while it is on screen or waiting`() = runTest {
        val queue = queue()
        queue.post(toast("showing"))
        queue.post(toast("waiting"))
        assertEquals(ToastOutcome.DUPLICATE, queue.post(toast("showing")))
        assertEquals(ToastOutcome.DUPLICATE, queue.post(toast("waiting")))
        advance(10 * SECOND)
        assertNull(queue.current.value)
    }

    @Test
    fun `a repeat soon after the toast left is dropped, a later one is shown`() = runTest {
        val queue = queue()
        queue.post(toast("goal"))
        advance(5 * SECOND)
        advance(30 * SECOND - 1)
        assertEquals(ToastOutcome.DUPLICATE, queue.post(toast("goal")))
        advance(1)
        assertEquals(ToastOutcome.ACCEPTED, queue.post(toast("goal")))
        assertEquals("goal", queue.current.value?.id)
    }

    @Test
    fun `do not disturb lets only the app's own urgent toasts interrupt playback`() {
        val appUrgent = toast("a", ToastPriority.URGENT, ToastOrigin.APP)
        val appNormal = toast("b", ToastPriority.NORMAL, ToastOrigin.APP)
        val phoneUrgent = toast("c", ToastPriority.URGENT, ToastOrigin.PHONE)
        val phoneNormal = toast("d", ToastPriority.NORMAL, ToastOrigin.PHONE)
        assertEquals(
            listOf(true, false, false, false),
            listOf(appUrgent, appNormal, phoneUrgent, phoneNormal).map { passesQuiet(it, playing = true, quietWhilePlaying = true) },
        )
    }

    @Test
    fun `do not disturb applies only while something plays and only when chosen`() {
        val phoneNormal = toast("d", ToastPriority.NORMAL, ToastOrigin.PHONE)
        assertTrue(passesQuiet(phoneNormal, playing = false, quietWhilePlaying = true))
        assertTrue(passesQuiet(phoneNormal, playing = true, quietWhilePlaying = false))
    }

    @Test
    fun `the queue keeps quiet toasts off the screen`() = runTest {
        val queue = queue()
        queue.quietWhilePlaying = true
        playing = true
        assertEquals(ToastOutcome.QUIET, queue.post(toast("message", origin = ToastOrigin.PHONE)))
        assertNull(queue.current.value)
        assertEquals(ToastOutcome.ACCEPTED, queue.post(toast("overheating", ToastPriority.URGENT)))
        playing = false
        assertEquals(ToastOutcome.ACCEPTED, queue.post(toast("message", origin = ToastOrigin.PHONE)))
    }

    @Test
    fun `OK on a toast with an action hands the action over and takes the toast down`() = runTest {
        val queue = queue()
        val switch = ToastAction("Switch to it", Command.Launch("in.startv.hotstar"))
        queue.post(toast("match").copy(action = switch))
        queue.post(toast("next"))
        assertEquals(switch, queue.confirm())
        assertEquals("next", queue.current.value?.id)
    }

    @Test
    fun `OK on a toast without an action leaves it alone`() = runTest {
        val queue = queue()
        assertNull(queue.confirm())
        queue.post(toast("plain"))
        assertNull(queue.confirm())
        assertEquals("plain", queue.current.value?.id)
    }

    @Test
    fun `dismissing takes down the toast on screen or one still waiting`() = runTest {
        val queue = queue()
        assertFalse(queue.dismiss())
        queue.post(toast("one"))
        queue.post(toast("two"))
        queue.post(toast("three"))
        assertTrue(queue.dismiss("two"))
        assertTrue(queue.dismiss())
        assertEquals("three", queue.current.value?.id)
        assertFalse(queue.dismiss("nobody"))
        advance(5 * SECOND)
        assertNull(queue.current.value)
    }

    @Test
    fun `a dismissed toast's leftover timer does not cut the next one short`() = runTest {
        val queue = queue()
        queue.post(toast("one"))
        queue.post(toast("two"))
        advance(4 * SECOND)
        queue.dismiss()
        advance(4 * SECOND)
        assertEquals("two", queue.current.value?.id)
        advance(SECOND)
        assertNull(queue.current.value)
    }
}
