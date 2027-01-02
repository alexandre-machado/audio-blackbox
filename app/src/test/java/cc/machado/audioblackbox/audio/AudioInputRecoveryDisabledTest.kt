package cc.machado.audioblackbox.audio

import android.media.AudioRecord
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** The store version ships without microphone recovery: these run in both versions. */
class AudioInputRecoveryDisabledTest {
    private val cfg = AudioConfig(sampleRateHz = 16_000, channelCount = 1,
        bufferDurationMinutes = 1)

    private fun recorder(read: (ByteArray) -> Int): AudioRecord = mock<AudioRecord>().also { r ->
        whenever(r.state).thenReturn(AudioRecord.STATE_INITIALIZED)
        whenever(r.recordingState).thenReturn(AudioRecord.RECORDSTATE_RECORDING)
        whenever(r.read(any<ByteArray>(), any(), any())).thenAnswer { call ->
            read(call.getArgument(0))
        }
    }

    private fun await(message: String, condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < until) Thread.yield()
        assertTrue(message, condition())
    }

    @Test fun disabledRecoveryKeepsMainReadBlockAndDoesNotReopen() {
        val readSize = AtomicInteger()
        val record = recorder { dest ->
            readSize.set(dest.size)
            AudioRecord.ERROR_DEAD_OBJECT
        }
        val opens = AtomicInteger()
        val engine = AudioCaptureEngine(config = cfg,
            minBufferSizeProvider = { 1_280 },
            audioRecordFactory = { _, _ -> opens.incrementAndGet(); record },
            recoveryEnabled = false,
            captureNanoTime = System::nanoTime)
        engine.start()
        await("main read error remains terminal when recovery disabled") {
            engine.state.value is CaptureState.Error
        }
        assertEquals(1_280, readSize.get())
        assertEquals(1, opens.get())
        engine.stop()
    }

    @Test fun disabledRecoveryStillPropagatesStartRecordingException() {
        val record = recorder { 0 }
        whenever(record.startRecording()).thenThrow(IllegalStateException("framework failure"))
        val engine = AudioCaptureEngine(config = cfg,
            minBufferSizeProvider = { 1_280 },
            audioRecordFactory = { _, _ -> record },
            recoveryEnabled = false)
        assertTrue(runCatching { engine.start() }.exceptionOrNull() is IllegalStateException)
    }
}
