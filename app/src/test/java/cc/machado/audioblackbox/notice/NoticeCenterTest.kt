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

    @Test fun genericLogCannotReplaceSpecificFailureInEitherArrivalOrder() {
        for (types in listOf(listOf(NoticeType.SAVE_FAILED, NoticeType.ERROR_LOG),
            listOf(NoticeType.ERROR_LOG, NoticeType.SAVE_FAILED))) {
            val center = NoticeCenter(Store()) { 10_000L }
            types.forEach { center.post(it) }
            assertEquals(NoticeType.SAVE_FAILED, center.claimBanner()?.type)
            assertEquals(2, center.state.value.entries.size)
        }
        var now = 10_000L
        val center = NoticeCenter(Store()) { now }
        center.post(NoticeType.SAVE_FAILED)
        assertEquals(NoticeType.SAVE_FAILED, center.claimBanner()?.type)
        now += 15_000L
        center.post(NoticeType.ERROR_LOG)
        assertNull("unread specific failure still outranks log", center.claimBanner())
    }

    @Test fun repeatedTypeUpdatesCardWithoutExtendingBannerUntilSixtySeconds() {
        val store = Store()
        var now = 1_000L
        val center = NoticeCenter(store) { now }
        center.post(NoticeType.MEMORY_CUT)
        assertEquals(NoticeType.MEMORY_CUT, center.claimBanner()?.type)
        now += 5_000L
        center.post(NoticeType.MEMORY_CUT)
        assertEquals(now, center.state.value.entries.single().atMillis)
        assertNull(center.claimBanner())
        val restarted = NoticeCenter(store) { now }
        restarted.post(NoticeType.MEMORY_CUT)
        assertNull(restarted.claimBanner())
        now += 60_000L
        restarted.post(NoticeType.MEMORY_CUT)
        assertEquals(NoticeType.MEMORY_CUT, restarted.claimBanner()?.type)
    }

    @Test fun saveAndLiveFailuresShowEveryNewBannerWhileOtherTypesKeepCooldown() {
        for (type in listOf(NoticeType.SAVE_FAILED, NoticeType.LIVE_FAILED)) {
            var now = 1_000L
            val center = NoticeCenter(Store()) { now }
            center.post(type)
            assertEquals(type, center.claimBanner()?.type)
            now += 10_000L
            center.post(type)
            assertEquals(type, center.claimBanner()?.type)
        }
        var now = 1_000L
        val center = NoticeCenter(Store()) { now }
        center.post(NoticeType.SWITCH_FAILED)
        assertEquals(NoticeType.SWITCH_FAILED, center.claimBanner()?.type)
        now += 10_000L
        center.post(NoticeType.SWITCH_FAILED)
        assertNull(center.claimBanner())
    }

    @Test fun existingErrorLogIsReachableWithoutNewBannerOrLampAndClearsWithLog() {
        val center = NoticeCenter(Store()) { 5_000L }
        center.syncErrorLog(true)
        assertEquals(NoticeType.ERROR_LOG, center.state.value.entries.single().type)
        assertFalse(center.state.value.hasUnseen)
        assertNull(center.claimBanner())
        center.syncErrorLog(false)
        assertTrue(center.state.value.entries.isEmpty())
    }

    @Test fun successfulRetryRemovesOnlyItsFailure() {
        val center = NoticeCenter(Store()) { 5_000L }
        center.post(NoticeType.SAVE_FAILED)
        center.post(NoticeType.LIVE_FAILED)
        center.acknowledge(NoticeType.SAVE_FAILED)
        assertEquals(NoticeType.LIVE_FAILED, center.state.value.entries.single().type)
        center.acknowledge(NoticeType.LIVE_FAILED)
        assertTrue(center.state.value.entries.isEmpty())
    }
}
