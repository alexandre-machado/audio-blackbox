package cc.machado.audioblackbox.audio

import android.net.Uri
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.MemoryProfile
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.export.StreamingExportTarget
import cc.machado.audioblackbox.export.OpusEncoding
import cc.machado.audioblackbox.export.OpusMemorySave
import cc.machado.audioblackbox.export.OggTestParser
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock

class OpusManualRetentionTest {
    private class CapturingSink : StreamingExportSink {
        val bytes = ByteArrayOutputStream()
        override fun openStreaming(displayName: String, mimeType: String): StreamingExportTarget {
            assertEquals("audio/ogg", mimeType)
            return object : StreamingExportTarget {
                override val uri: Uri get() = error("unused")
                override val fileDescriptor = FileDescriptor()
                override val outputStream = bytes
                override fun prepare() = Unit
                override fun finish() = Unit
                override fun refinalizeMetadata() = Unit
                override fun abortAndDelete() = Unit
                override fun close() = Unit
            }
        }
    }

    /** A manual minutes change must keep accepting packets through the real coordinator. */
    @Test fun coordinatorKeepsOpusPacketsAfterMinutesChangeAtEveryQuality() {
        for ((rate, channels) in listOf(16_000 to 1, 32_000 to 1, 44_100 to 2)) {
            val config = AudioConfig(sampleRateHz = rate, channelCount = channels,
                bufferDurationMinutes = 5)
            val sink = CapturingSink()
            val session = OpusMemorySession(MemoryProfile(SaveAudioFormat.OPUS, config),
                sink,
                totalCeilingBytes = OpusMemorySession.manualTotalBudget(config),
                codecFactory = { source -> object : OpusCodecSession {
                    override val outputChannels = source.channelCount
                    override val preSkipSamples48k = 0
                    override fun feed(pcm: ByteArray, offset: Int, length: Int,
                        packet: (ByteArray) -> Unit) { packet(byteArrayOf(0xf8.toByte(), 1, 2)) }
                    override fun poll(packet: (ByteArray) -> Unit) = Unit
                    override fun finish(packet: (ByteArray) -> Unit) = Unit
                    override fun close() = Unit
                } }, workerNanoTime = System::nanoTime)
            val coordinator = MemoryFormatSwitchCoordinator(session,
                MemoryFormatSwitchCoordinator.SessionFactory { error("no switch") },
                MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ -> error("no switch") },
                {})
            val frame = ByteArray(config.bytesPerSecond / 50) { 1 }
            repeat(10) { index ->
                assertTrue(coordinator.routeFrame(coordinator.beginRead(), frame, 0, frame.size,
                    index * 20_000_000L, (index + 1L) * 20_000_000L) is
                    MemoryFormatSwitchCoordinator.FrameResult.Routed)
                session.worker.pumpOnce()
            }
            assertTrue(session.updateManualRetention(config.copy(bufferDurationMinutes = 35)))
            repeat(10) { index ->
                assertTrue(coordinator.routeFrame(coordinator.beginRead(), frame, 0, frame.size,
                    (index + 10L) * 20_000_000L, (index + 11L) * 20_000_000L) is
                    MemoryFormatSwitchCoordinator.FrameResult.Routed)
                session.worker.pumpOnce()
            }
            assertEquals(20L, session.store.nextPacketSequence)
            assertEquals(0L, coordinator.totalDiscardedMicrophoneFrames)
            assertTrue(session.saveCurrent("blackbox_manual_minutes.ogg") is
                OpusMemorySave.Result.Saved)
            assertEquals(19_200L, OggTestParser.parse(sink.bytes.toByteArray())
                .pages.last().granule)
        }
    }

    /** A full packet timeline, including entry overhead and block rollover, keeps 30 minutes. */
    @Test fun thirtyMinuteBudgetKeepsThirtyMinutesAtEveryQualityAfterFillingPastWindow() {
        for ((rate, channels) in listOf(16_000 to 1, 32_000 to 1, 44_100 to 2)) {
            val config = AudioConfig(sampleRateHz = rate, channelCount = channels,
                bufferDurationMinutes = 30)
            val session = OpusMemorySession(MemoryProfile(SaveAudioFormat.OPUS, config),
                mock<StreamingExportSink>(),
                totalCeilingBytes = OpusMemorySession.manualTotalBudget(config),
                workerNanoTime = System::nanoTime)
            val packet = ByteArray(OpusEncoding.bitrate(config) / 8 / 50) { 0x55 }
            repeat(35 * 60 * 50) {
                assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
                    session.store.append(packet, 960))
            }
            assertTrue("$rate Hz kept ${session.bufferedDurationMillis} ms of 30 min",
                session.bufferedDurationMillis >= 30L * 60_000L - 1_000L)
            assertTrue("manual time cap still applies",
                session.bufferedDurationMillis <= 30L * 60_000L)
        }
    }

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
