package cc.machado.audioblackbox.audio

import cc.machado.audioblackbox.BuildConfig
import org.junit.Assert.fail
import org.junit.Assume.assumeFalse
import org.junit.Test

class OpusMemoryBuildGateTest {
    @Test fun finalBuildRejectsOpusMemoryRoute() {
        assumeFalse(BuildConfig.IS_TEST_VERSION)
        val engine = AudioCaptureEngine(config = AudioConfig())
        try {
            engine.installMemoryCoordinator(null)
            fail("Final build accepted the test-only Opus memory route")
        } catch (_: IllegalStateException) {
            // The BuildConfig gate rejects even a null installation.
        }
        try {
            engine.start(opusMemory = true)
            fail("Final build accepted test-only Opus capture")
        } catch (_: IllegalStateException) {
            // The actual start route has an independent gate.
        }
        try {
            engine.reportBufferAllocationRefused("test")
            fail("Final build accepted test-only Opus admission refusal seam")
        } catch (_: IllegalStateException) {
            // The Opus admission error seam is test-only too.
        }
    }
}
