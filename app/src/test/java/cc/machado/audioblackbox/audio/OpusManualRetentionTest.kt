package cc.machado.audioblackbox.audio

import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.MemoryProfile
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.export.StreamingExportSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock

class OpusManualRetentionTest {
    @Test fun manualOpusWindowUsesChosenMinutesAndCanChangeWithoutReplacingTheSession() {
        val five = AudioConfig(sampleRateHz = 16_000, channelCount = 1,
            bufferDurationMinutes = 5)
        val session = OpusMemorySession(MemoryProfile(SaveAudioFormat.OPUS, five),
            mock<StreamingExportSink>(),
            totalCeilingBytes = OpusMemorySession.manualTotalBudget(five),
            workerNanoTime = System::nanoTime)
        val initialCeiling = session.store.ceilingBytes
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            session.store.append(byteArrayOf(0xf8.toByte(), 0x11, 0x22), 960))
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            session.store.appendGap(8L * 60L * 48_000L,
                OpusPacketBlockStore.GapReason.PAUSE))
        assertEquals(5 * 60_000L, session.bufferedDurationMillis)
        assertEquals(session.store.endSample48k - 5L * 60L * 48_000L,
            session.minimumAudibleSample48k)

        assertTrue(session.updateManualRetention(five.copy(bufferDurationMinutes = 15)))
        assertTrue(session.store.ceilingBytes > initialCeiling)
        assertEquals("increasing retention cannot resurrect audio already cut",
            5 * 60_000L, session.bufferedDurationMillis)
        assertEquals(3L * 60L * 48_000L + 960L, session.minimumAudibleSample48k)
        assertTrue(OpusMemorySession.manualTotalBudget(AudioConfig(sampleRateHz = 44_100,
            channelCount = 2, bufferDurationMinutes = 45)) > 32L * 1024L * 1024L)
    }
}
