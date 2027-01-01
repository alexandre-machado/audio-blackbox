package cc.machado.audioblackbox.export

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.audio.AudioConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AacFinalizeFailureTest {
    /** Oracle: a failed muxer stop never copies a partly finalized .m4a to its destination. */
    @Test fun failedMuxerStopIsReportedBeforeAnyDestinationBytesAreWritten() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tempDir = File(context.cacheDir, "aac-finalize-${System.nanoTime()}").apply { mkdirs() }
        val output = ByteArrayOutputStream()
        try {
            val encoder = AacPayloadEncoder(tempDir) { throw IOException("injected muxer stop failure") }
            val pcm = ToneGenerator.tone(440.0, 16_000, 500, 1)
            try {
                encoder.encode(AudioConfig(16_000, 1), pcm, output) { false }
                fail("muxer finalization failure was ignored")
            } catch (failure: IOException) {
                assertTrue("wrong failure: $failure", failure.message?.contains("finalize AAC") == true)
            }
            assertEquals("partial AAC bytes reached the destination", 0, output.size())
            assertTrue("AAC temp file survived failure", tempDir.listFiles()?.isEmpty() == true)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
