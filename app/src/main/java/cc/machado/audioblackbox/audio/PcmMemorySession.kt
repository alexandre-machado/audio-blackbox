package cc.machado.audioblackbox.audio

import cc.machado.audioblackbox.export.StreamingAdtsWriter
import cc.machado.audioblackbox.export.StreamingAudioWriter
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.export.StreamingExportTarget
import cc.machado.audioblackbox.export.PcmAudioConverter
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
    private val nanoTime: () -> Long = System::nanoTime,
) : MemoryFormatSwitchCoordinator.MemorySession {
    init { require(profile.format == SaveAudioFormat.AAC) }
    private val signal = java.lang.Object()
    @Volatile private var preparedProfile: MemoryFormatSwitchCoordinator.MemoryProfile? = null
    private var accountedConfig = profile.config
    private var accountedFrames = 0L
    private var completedSamples48k = 0L
    @Volatile private var completedFormatSegments = 0
    @Volatile var lastSwitchLostBytes: Long = 0L
        private set
    override val catchUpRoundingTolerance48k: Long
        get() = completedFormatSegments.coerceAtMost(16).toLong()
    fun prepareConfigChange(config: AudioConfig) {
        preparedProfile = profile.copy(config = config)
    }
    fun onCaptureConfigChanged() {
        synchronized(signal) {
            preparedProfile?.let {
                if (accountedConfig.sampleRateHz != it.config.sampleRateHz ||
                    accountedConfig.channelCount != it.config.channelCount ||
                    accountedConfig.encoding != it.config.encoding) {
                    completedSamples48k += accountedFrames * 48_000L / accountedConfig.sampleRateHz
                    completedFormatSegments++
                    accountedFrames = 0L
                    accountedConfig = it.config
                }
                profile = it
                preparedProfile = null
            }
        }
    }
    @Volatile private var sealed = false
    private var gapCursor = LongArray(INITIAL_GAPS)
    private var gapSamples = LongArray(INITIAL_GAPS)
    private var gapCount = 0
    override val retainedSamples48k: Long get() = ring.bufferedDurationMillis() * 48L

    override fun offerFrame(pcm: ByteArray, offset: Int, length: Int,
        captureEndNanos: Long): MemoryFormatSwitchCoordinator.OfferResult {
        if (sealed) return MemoryFormatSwitchCoordinator.OfferResult.REFUSED
        synchronized(signal) {
            ring.write(pcm, offset, length)
            accountedFrames += length / accountedConfig.bytesPerFrame
            signal.notifyAll()
        }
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
        var pin: AutoCloseable? = null
        var target: StreamingExportTarget? = null
        var writer: StreamingAudioWriter? = null
        var turned = false
        var failure = MemoryFormatSwitchCoordinator.SaveFailure.STORAGE
        try {
            val targetConfig = profile.config
            lastSwitchLostBytes = 0L
            val oldestBeforeOpen = ring.oldestCursor()
            target = sink.openStreaming(displayName, "audio/aac")
            target.prepare()
            writer = writerFactory(target, targetConfig)
            // Opening MediaStore and the encoder can take longer than a microphone block. Pick
            // the first readable byte only after both are ready, especially in a full manual ring.
            pin = ring.pinSaveWindow()
            fun samplesBefore(cursor: Long): Long = synchronized(signal) {
                val oldest = ring.oldestCursor()
                val head = ring.writeCursor()
                val segments = ring.activeSegments(cursor.coerceAtLeast(oldest), head)
                val retained = segments.withIndex().sumOf { (index, segment) ->
                    val end = if (index + 1 < segments.size)
                        segments[index + 1].startOffset else head
                    val bytes = end - maxOf(cursor, oldest, segment.startOffset)
                    bytes / segment.config.bytesPerFrame * 48_000L / segment.config.sampleRateHz
                }
                completedSamples48k +
                    accountedFrames * 48_000L / accountedConfig.sampleRateHz - retained
            }
            var cursor = ring.oldestCursor()
            lastSwitchLostBytes = (cursor - oldestBeforeOpen).coerceAtLeast(0L)
            var samplesBeforeCursor = samplesBefore(cursor)
            var completedReadSamples48k = 0L
            var segmentFrames = 0L
            var sourceConfig: AudioConfig? = null
            var converter: PcmAudioConverter? = null
            var gapIndex = 0
            var copiedGapSamples48k = 0L
            var firstReachedHeadNanos: Long? = null
            var firstLapNanos: Long? = null
            var lappedReads = 0
            synchronized(signal) {
                while (gapIndex < gapCount && gapCursor[gapIndex] < cursor) {
                    copiedGapSamples48k += gapSamples[gapIndex]
                    gapIndex++
                }
            }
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
                        val nextConfig = checkNotNull(read.format)
                        if (sourceConfig != nextConfig) {
                            val former = sourceConfig
                            if (former != null) {
                                converter?.flush()?.let {
                                    if (it.isNotEmpty()) writer.write(it, 0, it.size)
                                }
                                completedReadSamples48k += segmentFrames * 48_000L /
                                    former.sampleRateHz
                            }
                            segmentFrames = 0L
                            sourceConfig = nextConfig
                            converter = PcmAudioConverter(nextConfig, targetConfig)
                        }
                        val converted = checkNotNull(converter).convert(read.bytes)
                        if (converted.isNotEmpty()) writer.write(converted, 0, converted.size)
                        segmentFrames += read.bytes.size / nextConfig.bytesPerFrame
                        cursor = read.nextCursor
                        continue
                    }
                    is ReadSinceResult.Lapped -> {
                        lastSwitchLostBytes += read.lostBytes
                        val now = nanoTime()
                        val first = firstLapNanos ?: now.also { firstLapNanos = it }
                        if (++lappedReads >= MAX_LAPPED_READS ||
                            now - first >= TimeUnit.SECONDS.toNanos(30)) {
                            failure = MemoryFormatSwitchCoordinator.SaveFailure.TIMEOUT
                            error("PCM memory saver was repeatedly overtaken by capture")
                        }
                        // If writing overtakes the saver, keep the still-readable tail. The
                        // timeline anchor advances by exactly the skipped PCM; no stale bytes
                        // are relabelled as another format or silently treated as captured.
                        converter?.flush()?.let {
                            if (it.isNotEmpty()) writer.write(it, 0, it.size)
                        }
                        sourceConfig?.let {
                            completedReadSamples48k += segmentFrames * 48_000L / it.sampleRateHz
                        }
                        segmentFrames = 0L
                        sourceConfig = null
                        converter = null
                        cursor = read.oldestAvailableCursor
                        samplesBeforeCursor = samplesBefore(cursor) - completedReadSamples48k
                        continue
                    }
                    else -> {
                        failure = MemoryFormatSwitchCoordinator.SaveFailure.SESSION_RESET
                        error("PCM memory lapped while saving to switch")
                    }
                }
                val copiedSamples = samplesBeforeCursor + completedReadSamples48k +
                    (sourceConfig?.let { segmentFrames * 48_000L / it.sampleRateHz } ?: 0L) +
                    copiedGapSamples48k
                val fixed = freezeWhenCaughtUp(copiedSamples)
                if (fixed != null) { turned = true; break }
                // Encoding retained minutes is finite work, not a catch-up failure. Start the
                // deadline only after the first empty read at the live capture head.
                val now = nanoTime()
                val reachedAt = firstReachedHeadNanos ?: now.also { firstReachedHeadNanos = it }
                if (now - reachedAt >= TimeUnit.SECONDS.toNanos(30)) {
                    failure = MemoryFormatSwitchCoordinator.SaveFailure.TIMEOUT
                    error("PCM memory saver could not catch capture")
                }
                synchronized(signal) { signal.wait(20) }
            }
            // No PCM is admitted after the atomic turn. Finalize its AAC tail off capture.
            converter?.flush()?.let { if (it.isNotEmpty()) writer.write(it, 0, it.size) }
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

    private companion object {
        const val INITIAL_GAPS = 16
        const val MAX_LAPPED_READS = 3
    }
}
