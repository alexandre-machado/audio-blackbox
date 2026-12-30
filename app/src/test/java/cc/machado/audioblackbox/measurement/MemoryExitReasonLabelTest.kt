package cc.machado.audioblackbox.measurement

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemoryExitReasonLabelTest {
    @Test fun androidExitReasons14To16HaveDistinctCorrectLabels() {
        assertEquals(14, ApplicationExitInfo.REASON_FREEZER)
        assertEquals(15, ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE)
        assertEquals(16, ApplicationExitInfo.REASON_PACKAGE_UPDATED)
        assertEquals("freezer", MemoryExitReasonLabel.label(14, false))
        assertEquals("package state change", MemoryExitReasonLabel.label(15, false))
        assertEquals("package updated", MemoryExitReasonLabel.label(16, false))
        assertEquals("congelamento", MemoryExitReasonLabel.label(14, true))
        assertEquals("mudança no estado do pacote", MemoryExitReasonLabel.label(15, true))
        assertEquals("pacote atualizado", MemoryExitReasonLabel.label(16, true))
        assertNull(MemoryExitReasonLabel.label(999, false))
    }
}
