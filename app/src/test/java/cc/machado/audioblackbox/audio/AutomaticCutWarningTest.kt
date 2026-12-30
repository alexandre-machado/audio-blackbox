package cc.machado.audioblackbox.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticCutWarningTest {
    @Test fun warningRequiresActualLostAudioAndClearsAfterStableHeadroom() {
        val warning = AutomaticCutWarning()
        warning.recordCut(0) // releasing an unused block did not erase audio
        assertFalse(warning.update(0, 30, 20, false))

        warning.recordCut(1024)
        assertTrue(warning.update(0, 30, 20, false))
        assertTrue(warning.update(29_999, 30, 20, false))
        assertFalse(warning.update(30_000, 30, 20, false))
    }

    @Test fun renewedPressureRestartsTheClearTimer() {
        val warning = AutomaticCutWarning()
        warning.recordCut(1024)
        assertTrue(warning.update(0, 30, 20, false))
        assertTrue(warning.update(20_000, 22, 20, true))
        assertTrue(warning.update(49_999, 30, 20, false))
        assertFalse(warning.update(79_999, 30, 20, false))
    }
}
