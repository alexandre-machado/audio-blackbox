package cc.machado.audioblackbox.audio

import android.net.Uri
import cc.machado.audioblackbox.export.OpusMemorySave
import cc.machado.audioblackbox.export.OggTestParser
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.export.StreamingExportTarget
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class MemoryFormatSwitchRealWorkerTest {
    /** Oracle: a real worker's 312-sample lag must seal, drain, and save its last frame. */
    @Test fun opusToAacTurnsAtEncoderDelayAndSavesDrainedTail() {
        for ((config, codecDelay) in listOf(
            AudioConfig(16_000, 1) to 312,
            AudioConfig(32_000, 1) to 312,
            AudioConfig(44_100, 1) to 1_272,
        )) {
        val oldProfile = MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.OPUS, config)
        val newProfile = MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.AAC, config)
        val store = OpusPacketBlockStore(blockSizeBytes = 128, maxBytes = 8192,
            saveReserveBytes = 0, allocationPageBytes = 1, nanoTime = System::nanoTime)
        val frameBytes = config.bytesPerSecond / 50
        val worker = OpusMemoryWorker(config, store, OpusPcmQueue(config, frameBytes, frameBytes * 100),
            { object : OpusCodecSession {
                override val outputChannels = 1
                override val preSkipSamples48k = codecDelay
                override fun feed(pcm: ByteArray, offset: Int, length: Int,
                    packet: (ByteArray) -> Unit) { packet(byteArrayOf(0xf8.toByte(), 1, 2)) }
                override fun poll(packet: (ByteArray) -> Unit) = Unit
                override fun finish(packet: (ByteArray) -> Unit) = Unit
                override fun close() = Unit
            } }, System::nanoTime)
        val savedBytes = ByteArrayOutputStream()
        val sink = object : StreamingExportSink {
            override fun openStreaming(displayName: String, mimeType: String) =
                object : StreamingExportTarget {
                    override val uri: Uri get() = error("unused")
                    override val fileDescriptor = FileDescriptor()
                    override val outputStream: OutputStream = savedBytes
                    override fun prepare() = Unit
                    override fun finish() = Unit
                    override fun refinalizeMetadata() = Unit
                    override fun abortAndDelete() = Unit
                    override fun close() = Unit
                }
        }
        val old = object : MemoryFormatSwitchCoordinator.MemorySession {
            override val profile = oldProfile
            override val retainedSamples48k: Long get() = 48_000L
            override fun offerFrame(pcm: ByteArray, offset: Int, length: Int,
                captureEndNanos: Long) = when (worker.offerPcm(pcm, offset, length, captureEndNanos)) {
                    OpusPcmQueue.OfferResult.ADDED -> MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED
                    else -> MemoryFormatSwitchCoordinator.OfferResult.REFUSED
                }
            override fun offerGap(durationSamples48k: Long,
                reason: MemoryFormatSwitchCoordinator.GapReason) = false
            override fun sealAt(captureEndSample48k: Long): Boolean {
                worker.requestFinish()
                worker.start()
                return true
            }
            override fun saveCatchingUp(displayName: String, sourceDrained: () -> Boolean,
                freezeWhenCaughtUp: (Long) -> Long?): MemoryFormatSwitchCoordinator.SaveResult =
                when (OpusMemorySave(store, worker::segments, sink,
                    catchUpTimeoutNanos = TimeUnit.SECONDS.toNanos(5))
                    .save(displayName, sourceDrained, mustDrainToEos = true,
                        freezeWhenCaughtUp = freezeWhenCaughtUp)) {
                    is OpusMemorySave.Result.Saved -> MemoryFormatSwitchCoordinator.SaveResult.Saved
                    is OpusMemorySave.Result.Failed ->
                        MemoryFormatSwitchCoordinator.SaveResult.Failed(
                            MemoryFormatSwitchCoordinator.SaveFailure.OTHER)
                }
            override fun isDrained() = worker.status.finished
            override fun close() = worker.close()
            override fun discard() = worker.discard(5, TimeUnit.SECONDS)
        }
        val next = object : MemoryFormatSwitchCoordinator.MemorySession {
            override val profile = newProfile
            override val retainedSamples48k = 0L
            override fun offerFrame(pcm: ByteArray, offset: Int, length: Int,
                captureEndNanos: Long) = MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED
            override fun offerGap(durationSamples48k: Long,
                reason: MemoryFormatSwitchCoordinator.GapReason) = true
            override fun sealAt(captureEndSample48k: Long) = true
            override fun saveCatchingUp(displayName: String, sourceDrained: () -> Boolean,
                freezeWhenCaughtUp: (Long) -> Long?) = MemoryFormatSwitchCoordinator.SaveResult.Saved
            override fun isDrained() = true
            override fun close() = Unit
            override fun discard() = true
        }
        val commits = mutableListOf<MemoryFormatSwitchCoordinator.MemoryProfile>()
        val coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { next },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                MemoryFormatSwitchCoordinator.PreparedInput(false)
            }, commits::add)
        repeat(50) { index ->
            val frame = ByteArray(frameBytes)
            assertTrue(coordinator.routeFrame(coordinator.beginRead(), frame, 0, frame.size,
                index * 20_000_000L, (index + 1L) * 20_000_000L)
                is MemoryFormatSwitchCoordinator.FrameResult.Routed)
            worker.pumpOnce()
        }
        assertEquals(48_000L, coordinator.capturedSamples48k)
        assertEquals(48_000L - codecDelay, store.endSample48k)
        assertEquals(MemoryFormatSwitchCoordinator.SwitchResult.Switched(48_000L, true),
            coordinator.switchTo(newProfile, "blackbox_old.ogg"))
        assertEquals(listOf(newProfile), commits)
        val saved = OggTestParser.parse(savedBytes.toByteArray())
        assertEquals(48_000L + codecDelay, saved.pages.last().granule)
        assertTrue(saved.packets.size >= 52)
        }
    }
}
