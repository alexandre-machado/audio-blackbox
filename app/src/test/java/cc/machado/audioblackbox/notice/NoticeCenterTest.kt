package cc.machado.audioblackbox.notice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeCenterTest {
    private class Store : NoticePersistence {
        var onDisk = StoredNotices()
        override fun load() = onDisk
        override fun save(value: StoredNotices) { onDisk = value }
    }

    @Test fun newestReplacesItsTypeAndTheOnlyPendingBanner() {
        val store = Store()
        var now = 1_000L
        val center = NoticeCenter(store) { now }
        center.post(NoticeType.MEMORY_CUT)
        center.post(NoticeType.ERROR_LOG)
        now = 2_000L
        center.post(NoticeType.MEMORY_CUT)
        assertEquals(2, center.state.value.entries.size)
        assertEquals(2_000L, center.state.value.entries.first().atMillis)
        assertEquals(NoticeType.MEMORY_CUT, center.claimBanner()?.type)
        assertNull(center.claimBanner())
        assertTrue(center.state.value.hasUnseen)
    }

    @Test fun readingCardClearsLampAndPendingBannerButKeepsItemsUntilAcknowledged() {
        val center = NoticeCenter(Store()) { 1_000L }
        center.post(NoticeType.SAVE_FAILED)
        center.markCardVisible()
        assertFalse(center.state.value.hasUnseen)
        assertNull(center.claimBanner())
        assertEquals(1, center.state.value.entries.size)
        center.acknowledge(NoticeType.SAVE_FAILED)
        assertTrue(center.state.value.entries.isEmpty())
    }

    @Test fun onlyTypeAndTimeSurviveProcessRecreationWithoutReplayingShownBanner() {
        val store = Store()
        val first = NoticeCenter(store) { 2_000L }
        first.post(NoticeType.PARTIAL_FILE, "private filename.ogg")
        val second = NoticeCenter(store) { 3_000L }
        assertEquals(NoticeType.PARTIAL_FILE, second.claimBanner()?.type)
        assertNull(second.state.value.entries.single().detail)
        assertTrue(second.state.value.hasUnseen)
        val third = NoticeCenter(store) { 4_000L }
        assertNull(third.claimBanner())
        third.markCardVisible()
        val fourth = NoticeCenter(store) { 5_000L }
        assertFalse(fourth.state.value.hasUnseen)
        assertEquals(1, fourth.state.value.entries.size)
    }
}
