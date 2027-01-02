package cc.machado.audioblackbox.ui

import cc.machado.audioblackbox.notice.NoticeType
import org.junit.Assert.assertEquals
import org.junit.Test

class NoticeBannerStateTest {
    @Test fun partialOggFileWarningStaysForTenSeconds() {
        assertEquals(10_000, baseNoticeDurationMillis(NoticeType.PARTIAL_FILE))
        assertEquals(6_000, baseNoticeDurationMillis(NoticeType.MEMORY_CUT))
    }
}
