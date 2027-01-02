package cc.machado.audioblackbox.ui.settings

import cc.machado.audioblackbox.notice.NoticeType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatRefusalFeedbackTest {
    @Test fun liveRefusalWithoutServiceNoticeRestoresInlineFormatError() {
        assertTrue(formatRefusalNeedsInlineError(false, emptyMap(), emptyMap()))
    }

    @Test fun serviceNoticeCarriesFailureWithoutDuplicateInlineError() {
        assertFalse(formatRefusalNeedsInlineError(false, emptyMap(),
            mapOf(NoticeType.SWITCH_FAILED to 1_000L)))
        assertFalse(formatRefusalNeedsInlineError(true, emptyMap(), emptyMap()))
    }
}
