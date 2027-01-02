package cc.machado.audioblackbox.measurement

import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioInputEventQueueTest {
    @Test fun callbacksNeverWriteSynchronouslyAndTheLastInputWinsAStorm() {
        val tasks = ArrayDeque<Runnable>()
        val delayed = ArrayDeque<() -> Unit>()
        val written = mutableListOf<String>()
        var wall = 1000L
        var elapsed = 1000L
        val queue = AudioInputEventQueue(Executor { tasks.addLast(it) }, written::add,
            nowMillis = { wall }, throttleMillis = { elapsed },
            schedule = { _, action -> delayed.addLast(action); Unit })
        queue.offer("inputs=type=7/id=8 reason=added")
        elapsed += 10
        queue.offer("inputs=type=15/id=1 reason=removed")
        elapsed += 10
        queue.offer("inputs=type=15/id=1 reason=latest")
        assertTrue("callback did no I/O", written.isEmpty())
        while (delayed.isNotEmpty()) delayed.removeFirst().invoke()
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertEquals(2, written.size)
        assertTrue(written[0].contains("reason=added"))
        assertTrue(written[1].contains("reason=latest"))
        assertTrue(written[1].contains("suppressed=2"))
        assertFalse(written.any { it.contains("inputs=type=15/id=1 reason=removed") })
    }

    @Test fun clockRollbackDoesNotDisableThrottlingOrLoseTheLatestInput() {
        val tasks = ArrayDeque<Runnable>()
        val delayed = ArrayDeque<() -> Unit>()
        val written = mutableListOf<String>()
        var wall = 10_000L
        var elapsed = 1_000L
        val queue = AudioInputEventQueue(Executor { tasks.addLast(it) }, written::add,
            nowMillis = { wall }, throttleMillis = { elapsed },
            schedule = { _, action -> delayed.addLast(action); Unit })
        queue.offer("inputs=first")
        wall = 50L
        elapsed += 5
        queue.offer("inputs=second")
        elapsed += 5
        queue.offer("inputs=third")
        delayed.removeFirst().invoke()
        tasks.removeFirst().run()
        assertEquals(2, written.size)
        assertTrue(written.last().contains("ABINPUT 50 inputs=third suppressed=2"))
    }

    @Test fun stormCannotGrowThePendingWriteQueueWithoutBound() {
        val tasks = ArrayDeque<Runnable>()
        val written = mutableListOf<String>()
        val queue = AudioInputEventQueue(Executor { tasks.addLast(it) }, written::add,
            nowMillis = { 1000L })
        repeat(500) { queue.offer("requested=system-default actual=none reason=$it") }
        assertEquals(1, tasks.size)
        tasks.removeFirst().run()
        assertEquals(64, written.size)
        assertTrue(written.last().contains("reason=499"))
    }
}
