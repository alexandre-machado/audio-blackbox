package cc.machado.audioblackbox.service

import android.media.AudioRecord
import cc.machado.audioblackbox.audio.AudioCaptureEngine
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.AutomaticMemoryPolicy
import cc.machado.audioblackbox.audio.CaptureState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class AutomaticSessionStartTest {
    @Test fun readErrorWithOldBufferStillAttachedResetsBeforeNextAutomaticStart() {
        val readEntered = CountDownLatch(1)
        val failRead = CountDownLatch(1)
        val stopEntered = CountDownLatch(1)
        val releaseStop = CountDownLatch(1)
        val record = mock<AudioRecord>()
        whenever(record.state).thenReturn(AudioRecord.STATE_INITIALIZED)
        whenever(record.recordingState).thenReturn(AudioRecord.RECORDSTATE_RECORDING)
        whenever(record.read(any<ByteArray>(), any(), any())).thenAnswer {
            readEntered.countDown()
            check(failRead.await(5, TimeUnit.SECONDS))
            AudioRecord.ERROR_DEAD_OBJECT
        }
        doAnswer {
            stopEntered.countDown()
            check(releaseStop.await(5, TimeUnit.SECONDS))
            null
        }.whenever(record).stop()
        val config = AudioConfig(bufferDurationMinutes = 5)
        val engine = AudioCaptureEngine(config = config, audioRecordFactory = { _, _ -> record },
            minBufferSizeProvider = { 4096 })
        try {
            engine.start(automaticMemory = true,
                automaticCeilingBlocks = AutomaticMemoryPolicy.minimumBlocks(config.bytesPerSecond))
            assertTrue("capture did not enter read", readEntered.await(5, TimeUnit.SECONDS))
            var resets = 0
            assertTrue("a live automatic session must retain its manager", prepareAutomaticSessionStart(engine) { resets++ })
            assertEquals(0, resets)

            failRead.countDown()
            assertTrue("read-error teardown did not reach stop", stopEntered.await(5, TimeUnit.SECONDS))
            assertTrue(engine.state.value is CaptureState.Error)
            assertNotNull("old automatic buffer must still be attached for this regression", engine.automaticMemorySnapshot())
            assertFalse("error state must start a fresh automatic session", prepareAutomaticSessionStart(engine) { resets++ })
            assertEquals("new session must clear old stable-ceiling/history state", 1, resets)
        } finally {
            failRead.countDown()
            releaseStop.countDown()
            engine.stop()
        }
    }
}
