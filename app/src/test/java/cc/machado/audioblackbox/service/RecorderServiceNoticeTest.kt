package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.notice.NoticeCenter
import cc.machado.audioblackbox.notice.NoticePersistence
import cc.machado.audioblackbox.notice.NoticeType
import cc.machado.audioblackbox.notice.StoredNotices
import cc.machado.audioblackbox.export.ExportState
import cc.machado.audioblackbox.export.ExportFailureReason
import cc.machado.audioblackbox.export.ForwardRecordingState
import cc.machado.audioblackbox.export.ForwardRecordingFailureReason
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecorderServiceNoticeTest {
    private fun center(): NoticeCenter = NoticeCenter(object : NoticePersistence {
        var value = StoredNotices()
        override fun load() = value
        override fun save(value: StoredNotices) { this.value = value }
    }) { 1_000L }

    @Test fun serviceOutcomeRemovesSaveAndLiveFailuresOnSuccessfulRetry() {
        val center = center()
        recordSaveNotice(center, ExportState.Error(ExportFailureReason.WRITE_FAILED, "save failed"))
        recordLiveNotice(center, ForwardRecordingState.Error(
            ForwardRecordingFailureReason.CAPTURE_NOT_ACTIVE, "live failed"))
        assertEquals(2, center.state.value.entries.size)
        recordSaveNotice(center, ExportState.Success("saved.m4a", 12))
        assertEquals(NoticeType.LIVE_FAILED, center.state.value.entries.single().type)
        recordLiveNotice(center, ForwardRecordingState.Success("live.m4a", 12))
        assertEquals(0, center.state.value.entries.size)
    }

    @Test fun explainedOpusErrorCreatesOneNoticeOnly() {
        val center = center()
        center.post(NoticeType.ENCODER_FAILED)
        recordSaveNotice(center, ExportState.Error(ExportFailureReason.WRITE_FAILED,
            "encoder failed"), setOf("encoder failed"))
        assertEquals(listOf(NoticeType.ENCODER_FAILED), center.state.value.entries.map { it.type })
    }

    @Test fun repeatedEncoderAndPartialFailuresEachReachNoticeCenter() {
        assumeTrue(cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION)
        val persistence = object : NoticePersistence {
            var value = StoredNotices()
            override fun load() = value
            override fun save(value: StoredNotices) { this.value = value }
        }
        var now = 1_000L
        val center = NoticeCenter(persistence) { now }
        for ((failure, type) in listOf(
            MemorySwitchNotice.ENCODER_FAILED to NoticeType.ENCODER_FAILED,
            MemorySwitchNotice.PARTIAL_FILE to NoticeType.PARTIAL_FILE)) {
            RecorderService.publishMemoryNotice(failure, center)
            val first = center.state.value.entries.first { it.type == type }.atMillis
            now += 1_000L
            RecorderService.publishMemoryNotice(failure, center)
            assertEquals(now, center.state.value.entries.first { it.type == type }.atMillis)
            assertEquals(1, center.state.value.entries.count { it.type == type })
            org.junit.Assert.assertTrue(center.state.value.entries.first { it.type == type }.atMillis > first)
        }
    }
}
