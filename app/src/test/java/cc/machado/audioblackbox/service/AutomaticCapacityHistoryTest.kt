package cc.machado.audioblackbox.service

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticCapacityHistoryTest {
    private val first = LocalDate.of(2026, 12, 1)

    @Test fun storesOnlyDailyExtremaAndWritesOnlyWhenTheyChange() {
        val storage = FakeStorage()
        val history = AutomaticCapacityHistory(storage)
        assertTrue(history.record(first, 10))
        assertFalse(history.record(first, 10))
        assertTrue(history.record(first, 20))
        assertFalse(history.record(first, 15))
        assertTrue(history.record(first, 8))
        assertEquals(3, storage.writes)
        assertEquals(8 to 20, history.range(first))
        assertEquals("Automatic memory daily capacity (last 7 days): 2026-12-01=8..20 min",
            history.diagnosticLine(first))
    }

    @Test fun midnightSeventhAndEighthDayKeepExactlyTheRecentWeek() {
        val storage = FakeStorage()
        val history = AutomaticCapacityHistory(storage)
        history.record(first, 8)
        history.record(first.plusDays(1), 12)
        history.record(first.plusDays(6), 15)
        assertEquals(8 to 15, history.range(first.plusDays(6)))
        history.record(first.plusDays(7), 20)
        assertEquals(12 to 20, history.range(first.plusDays(7)))
        assertFalse(storage.value.orEmpty().contains("2026-12-01"))
        assertEquals(3, storage.value.orEmpty().split(';').size)
    }

    @Test fun backwardClockDoesNotShowOrRetainFutureDayAfterNewObservation() {
        val storage = FakeStorage()
        val history = AutomaticCapacityHistory(storage)
        history.record(first.plusDays(7), 25)
        assertNull(history.range(first.plusDays(5)))
        history.record(first.plusDays(5), 11)
        assertEquals(11 to 11, history.range(first.plusDays(5)))
        assertFalse(storage.value.orEmpty().contains("2026-12-08"))
    }

    @Test fun reopeningLoadsOnlyValidStoredExtrema() {
        val storage = FakeStorage()
        AutomaticCapacityHistory(storage).record(first, 9)
        AutomaticCapacityHistory(storage).record(first, 18)
        assertEquals(9 to 18, AutomaticCapacityHistory(storage).range(first))
    }

    @Test fun invalidPersistedValuesAreIgnoredAndReplacedOnNextExtremum() {
        val storage = FakeStorage("garbage;2026-12-01,2,30;2026-12-02,40,20;not-a-day,8,9")
        val history = AutomaticCapacityHistory(storage)
        assertNull(history.range(first.plusDays(1)))
        assertTrue(history.record(first.plusDays(1), 12))
        assertEquals("2026-12-02,12,12", storage.value)
    }

    private class FakeStorage(initial: String? = null) : AutomaticCapacityHistory.Storage {
        var value: String? = initial
        var writes = 0
        override fun read(): String? = value
        override fun write(value: String) { this.value = value; writes++ }
    }
}
