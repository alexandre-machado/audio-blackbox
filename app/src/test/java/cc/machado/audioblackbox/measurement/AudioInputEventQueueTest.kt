package cc.machado.audioblackbox.measurement

import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioInputEventQueueTest {
    @Test fun callbacksNeverWriteSynchronouslyAndAcceptedLinesKeepTheirOrder() {
        val tasks = ArrayDeque<Runnable>()
        val written = mutableListOf<String>()
        var now = 1000L
        val queue = AudioInputEventQueue(Executor { tasks.addLast(it) }, written::add) { now }
        queue.offer("inputs=type=7/id=8 reason=added")
        now += 10
        queue.offer("inputs=type=15/id=1 reason=removed")
        queue.offer("requested=system-default actual=none reason=removed")
        assertTrue("main callback did no I/O", written.isEmpty())
        now += 300
        queue.offer("inputs=type=15/id=1 reason=stable")
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertEquals(3, written.size)
        assertTrue(written[0].contains("reason=added"))
        assertTrue(written[1].contains("actual=none"))
        assertTrue(written[1].contains("suppressed=1"))
        assertTrue(written[2].contains("reason=stable"))
        assertFalse(written.any { it.contains("inputs=type=15/id=1 reason=removed") })
    }

    @Test fun stormCannotGrowThePendingWriteQueueWithoutBound() {
        val tasks = ArrayDeque<Runnable>()
        val queue = AudioInputEventQueue(Executor { tasks.addLast(it) }, {}) { 1000L }
        repeat(500) { queue.offer("requested=system-default actual=none reason=$it") }
        assertEquals(64, tasks.size)
    }
}
