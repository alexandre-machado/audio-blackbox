package cc.machado.audioblackbox.export

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.audio.AudioConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AacFinalizeFailureTest {
    /** A failed stop after the index is written keeps a verified, readable AAC file. */
    @Test fun failedStopAfterIndexIsAcceptedOnlyAfterIndependentProbe() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tempDir = File(context.cacheDir, "aac-indexed-${System.nanoTime()}").apply { mkdirs() }
        val output = ByteArrayOutputStream()
        try {
            val encoder = AacPayloadEncoder(tempDir) { muxer ->
                muxer.stop()
                throw IllegalStateException("injected failure after index")
            }
            val pcm = ToneGenerator.tone(440.0, 16_000, 500, 1)

            encoder.encode(AudioConfig(16_000, 1), pcm, output) { false }

            assertTrue("verified AAC was not copied", output.size() > 8)
            assertEquals("ftyp", output.toByteArray().copyOfRange(4, 8)
                .toString(Charsets.US_ASCII))
            assertTrue(tempDir.listFiles()?.isEmpty() == true)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test fun failedStopWithTruncatedIndexStillRefusesOutput() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tempDir = File(context.cacheDir, "aac-truncated-index-${System.nanoTime()}").apply { mkdirs() }
        val output = ByteArrayOutputStream()
        try {
            val encoder = AacPayloadEncoder(tempDir) { muxer ->
                muxer.stop()
                RandomAccessFile(tempDir.listFiles()!!.single(), "rw").use { it.setLength(8) }
                throw IllegalStateException("injected failure after truncated index")
            }
            val pcm = ToneGenerator.tone(440.0, 16_000, 500, 1)

            try {
                encoder.encode(AudioConfig(16_000, 1), pcm, output) { false }
                fail("AAC without a complete index was accepted")
            } catch (failure: IOException) {
                assertTrue("wrong failure: $failure", failure.message?.contains("finalize AAC") == true)
            }
            assertEquals(0, output.size())
            assertTrue(tempDir.listFiles()?.isEmpty() == true)
        } finally {
            tempDir.deleteRecursively()
        }
    }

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
