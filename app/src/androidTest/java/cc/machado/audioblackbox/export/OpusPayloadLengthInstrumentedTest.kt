package cc.machado.audioblackbox.export

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.RingBuffer
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpusPayloadLengthInstrumentedTest {
    @Test fun nonMillisecondStereoWindowEncodesWithoutAnEstimatedByteEquality() {
        val config = AudioConfig(sampleRateHz = 44_100, channelCount = 2)
        val ring = RingBuffer(64 * 1024, initialConfig = config)
        ring.write(ByteArray(7_168))
        val plan = BoundedExportPlanner.plan(0, ring.writeCursor(), 1_000_000,
            emptyList(), config, 60_000)
        val reader = BoundedExportReader(plan, ring::readSince, 4_096)
        val source = object : PlannedPayloadChunkSource {
            override fun nextChunk(): ByteArray? = reader.nextChunk()
            override fun verifySourceComplete() = reader.verifyComplete()
        }
        val output = ByteArrayOutputStream()
        try {
            OpusPayloadEncoder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
                .encode(config, plan.totalOutputBytes, source, output) { false }
            assertTrue(output.size() > 0)
        } finally {
            reader.close()
        }
    }
}
