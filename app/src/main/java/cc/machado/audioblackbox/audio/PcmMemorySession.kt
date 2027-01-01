package cc.machado.audioblackbox.audio

import cc.machado.audioblackbox.export.StreamingAdtsWriter
import cc.machado.audioblackbox.export.StreamingAudioWriter
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.export.StreamingExportTarget
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.util.concurrent.TimeUnit

/** PCM side of a test-version memory handoff. The normal AAC exporter reads this same ring. */
internal class PcmMemorySession(
    @Volatile override var profile: MemoryFormatSwitchCoordinator.MemoryProfile,
    val ring: RingBuffer,
    private val sink: StreamingExportSink,
    val automaticMemory: Boolean = false,
    private val writerFactory: (StreamingExportTarget, AudioConfig) -> StreamingAudioWriter =
        ::StreamingAdtsWriter,
) : MemoryFormatSwitchCoordinator.MemorySession {
    init { require(profile.format == SaveAudioFormat.AAC) }
    private val signal = java.lang.Object()
    @Volatile private var preparedProfile: MemoryFormatSwitchCoordinator.MemoryProfile? = null
    fun prepareConfigChange(config: AudioConfig) {
        preparedProfile = profile.copy(config = config)
    }
    fun onCaptureConfigChanged() {
        preparedProfile?.let { profile = it; preparedProfile = null }
    }
    @Volatile private var sealed = false
    private var gapCursor = LongArray(INITIAL_GAPS)
    private var gapSamples = LongArray(INITIAL_GAPS)
    private var gapCount = 0
    override val retainedSamples48k: Long get() = ring.bufferedDurationMillis() * 48L

    override fun offerFrame(pcm: ByteArray, offset: Int, length: Int,
        captureEndNanos: Long): MemoryFormatSwitchCoordinator.OfferResult {
        if (sealed) return MemoryFormatSwitchCoordinator.OfferResult.REFUSED
        ring.write(pcm, offset, length)
        synchronized(signal) { signal.notifyAll() }
        return MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED
    }

    override fun offerGap(durationSamples48k: Long,
        reason: MemoryFormatSwitchCoordinator.GapReason): Boolean {
        if (sealed || durationSamples48k < 0) return false
        synchronized(signal) {
            if (gapCount == gapCursor.size) {
                gapCursor = gapCursor.copyOf(gapCursor.size * 2)
                gapSamples = gapSamples.copyOf(gapSamples.size * 2)
            }
            gapCursor[gapCount] = ring.writeCursor()
            gapSamples[gapCount] = durationSamples48k
            gapCount++
            signal.notifyAll()
        }
        return true
    }

    override fun sealAt(captureEndSample48k: Long): Boolean {
        sealed = true
        synchronized(signal) { signal.notifyAll() }
        return true
    }

    override fun saveCatchingUp(displayName: String, sourceDrained: () -> Boolean,
        freezeWhenCaughtUp: (Long) -> Long?): MemoryFormatSwitchCoordinator.SaveResult {
        val pin = ring.pinSaveWindow()
        var target: StreamingExportTarget? = null
        var writer: StreamingAudioWriter? = null
        var turned = false
        var failure = MemoryFormatSwitchCoordinator.SaveFailure.STORAGE
        try {
            var cursor = ring.oldestCursor()
            var gapIndex = 0
            var copiedGapSamples48k = 0L
            synchronized(signal) {
                while (gapIndex < gapCount && gapCursor[gapIndex] < cursor) {
                    copiedGapSamples48k += gapSamples[gapIndex]
                    gapIndex++
                }
            }
            val startNanos = System.nanoTime()
            target = sink.openStreaming(displayName, "audio/aac")
            target.prepare()
            writer = writerFactory(target, profile.config)
            while (true) {
                val nextGap = synchronized(signal) {
                    if (gapIndex < gapCount) gapCursor[gapIndex] to gapSamples[gapIndex] else null
                }
                if (nextGap != null && nextGap.first <= cursor) {
                    writer.writeGap(nextGap.second / 48L)
                    copiedGapSamples48k += nextGap.second
                    gapIndex++
                    continue
                }
                val maxRead = if (nextGap == null) 64 * 1024 else
                    minOf(64L * 1024, nextGap.first - cursor).toInt().coerceAtLeast(1)
                val read = ring.readSince(cursor, maxRead)
                when (read) {
                    is ReadSinceResult.Data -> if (read.bytes.isNotEmpty()) {
                        writer.write(read.bytes, 0, read.bytes.size)
                        cursor = read.nextCursor
                        continue
                    }
                    else -> {
                        failure = MemoryFormatSwitchCoordinator.SaveFailure.SESSION_RESET
                        error("PCM memory lapped while saving to switch")
                    }
                }
                val copiedSamples = cursor / profile.config.bytesPerFrame * 48_000L /
                    profile.config.sampleRateHz + copiedGapSamples48k
                val fixed = freezeWhenCaughtUp(copiedSamples)
                if (fixed != null) { turned = true; break }
                if (System.nanoTime() - startNanos >= TimeUnit.SECONDS.toNanos(30)) {
                    failure = MemoryFormatSwitchCoordinator.SaveFailure.TIMEOUT
                    error("PCM memory saver could not catch capture")
                }
                synchronized(signal) { signal.wait(20) }
            }
            // No PCM is admitted after the atomic turn. Finalize its AAC tail off capture.
            writer.finish()
            target.finish()
            target.refinalizeMetadata()
            return MemoryFormatSwitchCoordinator.SaveResult.Saved
        } catch (_: Throwable) {
            runCatching { writer?.close() }
            if (!turned && runCatching { target?.abortAndDelete() }.isFailure)
                failure = MemoryFormatSwitchCoordinator.SaveFailure.CLEANUP
            return MemoryFormatSwitchCoordinator.SaveResult.Failed(failure)
        } finally {
            runCatching { writer?.close() }
            runCatching { target?.close() }
            runCatching { pin?.close() }
        }
    }

    override fun isDrained(): Boolean = sealed
    override fun close() { sealed = true }
    override fun discard(): Boolean { ring.clear(); return true }

    private companion object { const val INITIAL_GAPS = 16 }
}
