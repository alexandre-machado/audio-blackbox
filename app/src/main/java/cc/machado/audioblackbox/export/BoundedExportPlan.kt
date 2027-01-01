package cc.machado.audioblackbox.export

import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.FormatSegment
import cc.machado.audioblackbox.audio.PauseGap
import cc.machado.audioblackbox.audio.ReadSinceResult
import java.io.IOException

/**
 * One segment of a bounded export's output stream, in ring-buffer cursor space rather than array
 * space (issue #72). A [Raw] segment is real PCM that must be read from the ring buffer via
 * [cc.machado.audioblackbox.audio.RingBuffer.readSince] (recorded under [config]); a [Silence]
 * segment is wall-clock gap filling that never touches the ring buffer at all.
 */
sealed interface PlanSegment {
    val length: Long

    data class Raw(
        val cursorStart: Long,
        override val length: Long,
        val config: AudioConfig = AudioConfig(),
    ) : PlanSegment

    data class Silence(override val length: Long) : PlanSegment
}

/** The fully-resolved shape of one bounded export: [segments] to read/synthesize in order,
 * [totalOutputBytes] declared in [targetConfig], and [targetConfig] itself (issue #194). */
data class BoundedExportPlan(
    val segments: List<PlanSegment>,
    val totalOutputBytes: Long,
    val targetConfig: AudioConfig = AudioConfig(),
)

/**
 * Computes a [BoundedExportPlan] for one bounded "save the past" export without ever touching PCM
 * bytes (issue #72, multi-format segments in issue #194).
 */
object BoundedExportPlanner {

    fun plan(
        startCursor: Long,
        rawLength: Long,
        windowStart: Long,
        gaps: List<PauseGap>,
        config: AudioConfig,
        targetDurationMillis: Long,
    ): BoundedExportPlan = plan(
        startCursor = startCursor,
        rawLength = rawLength,
        windowStart = windowStart,
        gaps = gaps,
        segments = listOf(FormatSegment(startCursor, config)),
        targetConfig = config,
        targetDurationMillis = targetDurationMillis,
    )

    fun plan(
        startCursor: Long,
        rawLength: Long,
        windowStart: Long,
        gaps: List<PauseGap>,
        segments: List<FormatSegment>,
        targetConfig: AudioConfig,
        targetDurationMillis: Long,
    ): BoundedExportPlan {
        require(startCursor >= 0) { "startCursor must not be negative, was $startCursor" }
        require(rawLength >= 0) { "rawLength must not be negative, was $rawLength" }
        require(targetDurationMillis >= 0) {
            "targetDurationMillis must not be negative, was $targetDurationMillis"
        }

        val rawEndCursor = startCursor + rawLength
        val activeSegs = if (segments.isNotEmpty()) {
            segments.sortedBy { it.startOffset }
        } else {
            listOf(FormatSegment(startCursor, targetConfig))
        }

        // 1. Calculate raw sub-ranges across format segments
        data class RawSubRange(val start: Long, val end: Long, val config: AudioConfig)
        val subRanges = mutableListOf<RawSubRange>()
        for (i in activeSegs.indices) {
            val seg = activeSegs[i]
            val nextStart = if (i + 1 < activeSegs.size) activeSegs[i + 1].startOffset else rawEndCursor
            val rStart = maxOf(startCursor, seg.startOffset)
            val rEnd = minOf(rawEndCursor, nextStart)
            if (rEnd > rStart) {
                subRanges += RawSubRange(rStart, rEnd, seg.config)
            }
        }
        if (subRanges.isEmpty() && rawLength > 0L) {
            subRanges += RawSubRange(startCursor, rawEndCursor, targetConfig)
        }

        // Calculate total raw duration
        var totalRawDurationMillis = 0L
        for (sr in subRanges) {
            totalRawDurationMillis += millisFor(sr.end - sr.start, sr.config.bytesPerSecond)
        }

        // Where this window ends in WALL CLOCK -- the clock `gaps` timestamps are in.
        //
        // It is NOT `windowStart + totalRawDurationMillis` (issue #328). That advances a wall-clock
        // instant by an audio-only duration, so it lands short of the window's real end by exactly
        // the interruption time inside the window. Gaps past that under-computed end used to clamp
        // to zero length and get filtered out, so no silence was planned for them and the export
        // came out short by precisely the interruptions it exists to splice. Worse, it compounded:
        // every dropped gap left the end a further gap-length below reality, making the next gap
        // likelier to fall outside too.
        //
        // So account for gap time in the end as well, oldest gap first, growing the end by each gap
        // as it is accepted. This is the same bookkeeping the planning loop below runs on
        // `currentWallClock` (advance by audio time, advance by gap time), which is what keeps the
        // two from disagreeing again. Gaps do not overlap, so accepting one only ever pushes the
        // end later: a single ascending pass is enough, and the result does not depend on the order
        // the caller supplied.
        var windowEnd = windowStart + totalRawDurationMillis
        val relevantGaps = mutableListOf<PauseGap>()
        for (gap in gaps.sortedBy { it.startTimestampMillis }) {
            // Past the end, the gap postdates the newest buffered sample entirely, so there is no
            // window for it to belong to -- and no later gap can qualify either, since they start
            // later still. A gap starting exactly AT the end is kept: that is an interruption the
            // user saved immediately after it ended (resume, then export before much new audio
            // arrived), and dropping it would shorten the file by that interruption, which is the
            // very defect this accounting exists to prevent. It plans as trailing silence.
            if (gap.startTimestampMillis > windowEnd) break
            // A gap that straddles the start of the buffered window contributes only the part
            // inside it; one that ended before the window has nothing left to be spliced between.
            val clippedStart = maxOf(gap.startTimestampMillis, windowStart)
            if (gap.endTimestampMillis <= clippedStart) continue
            relevantGaps += PauseGap(clippedStart, gap.endTimestampMillis)
            windowEnd += gap.endTimestampMillis - clippedStart
        }

        val rawSegments = mutableListOf<PlanSegment>()
        var currentWallClock = windowStart
        var gapIndex = 0

        for (sr in subRanges) {
            var rangeCursor = sr.start
            val rangeBytesPerSecond = sr.config.bytesPerSecond
            val rangeBytesPerFrame = sr.config.bytesPerFrame

            while (rangeCursor < sr.end) {
                if (gapIndex < relevantGaps.size) {
                    val nextGap = relevantGaps[gapIndex]
                    if (nextGap.startTimestampMillis <= currentWallClock) {
                        // Gap is right now
                        val silenceBytes = alignDown(
                            bytesFor(nextGap.durationMillis, targetConfig.bytesPerSecond),
                            targetConfig.bytesPerFrame,
                        )
                        if (silenceBytes > 0) {
                            rawSegments += PlanSegment.Silence(silenceBytes)
                        }
                        currentWallClock += nextGap.durationMillis
                        gapIndex++
                        continue
                    }

                    val msUntilGap = nextGap.startTimestampMillis - currentWallClock
                    val bytesUntilGap = alignDown(bytesFor(msUntilGap, rangeBytesPerSecond), rangeBytesPerFrame)
                    val availableBytes = sr.end - rangeCursor
                    val takeBytes = minOf(availableBytes, bytesUntilGap)

                    if (takeBytes > 0) {
                        rawSegments += PlanSegment.Raw(rangeCursor, takeBytes, sr.config)
                        rangeCursor += takeBytes
                        if (takeBytes == bytesUntilGap) {
                            // We hit the gap exactly, avoid truncation leaving us just shy of it
                            currentWallClock = nextGap.startTimestampMillis
                        } else {
                            currentWallClock += millisFor(takeBytes, rangeBytesPerSecond)
                        }
                    } else if (bytesUntilGap <= 0) {
                        // Reached gap boundary
                        val silenceBytes = alignDown(
                            bytesFor(nextGap.durationMillis, targetConfig.bytesPerSecond),
                            targetConfig.bytesPerFrame,
                        )
                        if (silenceBytes > 0) {
                            rawSegments += PlanSegment.Silence(silenceBytes)
                        }
                        currentWallClock += nextGap.durationMillis
                        gapIndex++
                    }
                } else {
                    val remainingBytes = sr.end - rangeCursor
                    if (remainingBytes > 0) {
                        rawSegments += PlanSegment.Raw(rangeCursor, remainingBytes, sr.config)
                        rangeCursor += remainingBytes
                        currentWallClock += millisFor(remainingBytes, rangeBytesPerSecond)
                    }
                }
            }
        }

        // Remaining gaps at the end
        while (gapIndex < relevantGaps.size) {
            val gap = relevantGaps[gapIndex++]
            val silenceBytes = alignDown(
                bytesFor(gap.durationMillis, targetConfig.bytesPerSecond),
                targetConfig.bytesPerFrame,
            )
            if (silenceBytes > 0) {
                rawSegments += PlanSegment.Silence(silenceBytes)
            }
        }

        // Calculate total output duration
        val totalDurationMillis = rawSegments.sumOf { seg ->
            when (seg) {
                is PlanSegment.Raw -> millisFor(seg.length, seg.config.bytesPerSecond)
                is PlanSegment.Silence -> millisFor(seg.length, targetConfig.bytesPerSecond)
            }
        }

        val trimmedSegments = if (totalDurationMillis > targetDurationMillis) {
            dropLeadingDuration(rawSegments, totalDurationMillis - targetDurationMillis, targetConfig)
        } else {
            rawSegments
        }

        val totalOutputBytes = trimmedSegments.sumOf { seg ->
            when (seg) {
                is PlanSegment.Raw -> {
                    if (seg.config.sampleRateHz == targetConfig.sampleRateHz &&
                        seg.config.channelCount == targetConfig.channelCount) {
                        seg.length
                    } else {
                        val ms = millisFor(seg.length, seg.config.bytesPerSecond)
                        alignDown(bytesFor(ms, targetConfig.bytesPerSecond), targetConfig.bytesPerFrame)
                    }
                }
                is PlanSegment.Silence -> seg.length
            }
        }

        return BoundedExportPlan(
            segments = trimmedSegments,
            totalOutputBytes = totalOutputBytes,
            targetConfig = targetConfig,
        )
    }

    private fun dropLeadingDuration(
        segments: List<PlanSegment>,
        excessMillis: Long,
        targetConfig: AudioConfig,
    ): List<PlanSegment> {
        var remainingMsToDrop = excessMillis
        val result = mutableListOf<PlanSegment>()
        for (segment in segments) {
            if (remainingMsToDrop <= 0L) {
                result += segment
                continue
            }
            val segMs = when (segment) {
                is PlanSegment.Raw -> millisFor(segment.length, segment.config.bytesPerSecond)
                is PlanSegment.Silence -> millisFor(segment.length, targetConfig.bytesPerSecond)
            }
            if (segMs <= remainingMsToDrop) {
                remainingMsToDrop -= segMs
                continue
            }
            val keptMs = segMs - remainingMsToDrop
            remainingMsToDrop = 0L
            result += when (segment) {
                is PlanSegment.Raw -> {
                    val keptBytes = alignDown(
                        bytesFor(keptMs, segment.config.bytesPerSecond),
                        segment.config.bytesPerFrame,
                    )
                    val dropBytes = segment.length - keptBytes
                    PlanSegment.Raw(segment.cursorStart + dropBytes, keptBytes, segment.config)
                }
                is PlanSegment.Silence -> {
                    val keptBytes = alignDown(
                        bytesFor(keptMs, targetConfig.bytesPerSecond),
                        targetConfig.bytesPerFrame,
                    )
                    PlanSegment.Silence(keptBytes)
                }
            }
        }
        return result
    }

    private fun bytesFor(millis: Long, bytesPerSecond: Int): Long =
        ((millis * bytesPerSecond) / MILLIS_PER_SECOND).coerceAtLeast(0L)

    private fun millisFor(bytes: Long, bytesPerSecond: Int): Long =
        if (bytesPerSecond > 0) (bytes * MILLIS_PER_SECOND) / bytesPerSecond else 0L

    private fun alignDown(bytes: Long, bytesPerFrame: Int): Long = bytes - (bytes % bytesPerFrame)

    private const val MILLIS_PER_SECOND = 1000L
}

/** Thrown when a [BoundedExportReader] discovers, mid-drain, that the ring buffer no longer holds
 * a byte range the plan committed to reading (issue #72 / #29). */
sealed class BoundedExportDrainException(
    val reason: ExportFailureReason,
    message: String,
) : IOException(message) {

    /**
     * [segmentIndex]/[drainOffsetBytes]/[elapsedMillisSinceDrainStart] (issue #385) let a lap that
     * still occurs after [ExportEngine]'s startup headroom be told apart from one it was never
     * meant to catch: a low [segmentIndex]/[drainOffsetBytes]/[elapsedMillisSinceDrainStart] (the
     * very first chunk(s) of the drain) points at the same leading-edge race the headroom exists
     * for -- meaning the headroom itself needs to be bigger -- while a lap deep into the drain (a
     * high [drainOffsetBytes]/[elapsedMillisSinceDrainStart], possibly a later [segmentIndex])
     * points at something new: the encoder or writer falling behind mid-export, a different
     * problem the headroom cannot fix by construction. Before this, every lap produced the exact
     * same log line regardless of which of these it was (issue #385's field evidence could not
     * distinguish them after the fact).
     */
    class CursorLapped(
        requestedCursor: Long,
        oldestAvailableCursor: Long,
        lostBytes: Long,
        val segmentIndex: Int,
        val drainOffsetBytes: Long,
        val elapsedMillisSinceDrainStart: Long,
    ) : BoundedExportDrainException(
            ExportFailureReason.CURSOR_LAPPED,
            "bounded export drain fell behind: cursor $requestedCursor lapped, " +
                "$lostBytes bytes lost, oldest available is now $oldestAvailableCursor " +
                "(segmentIndex=$segmentIndex, drainOffsetBytes=$drainOffsetBytes, " +
                "elapsedMillisSinceDrainStart=$elapsedMillisSinceDrainStart)",
        )

    class StreamWasReset(requestedCursor: Long, currentCursor: Long) :
        BoundedExportDrainException(
            ExportFailureReason.STREAM_RESET,
            "bounded export drain's cursor $requestedCursor was reset under it (current cursor " +
                "$currentCursor) -- capture buffer was cleared mid-export",
        )

    class CaptureStopped(cursor: Long) :
        BoundedExportDrainException(
            ExportFailureReason.NO_AUDIO_BUFFERED,
            "capture stopped while draining the bounded export at cursor $cursor",
        )
}

/**
 * Bounded [PayloadChunkSource] over a [BoundedExportPlan]: pulls PCM for [PlanSegment.Raw] ranges
 * from [readSinceProvider] (`RingBuffer.readSince`) in chunks of at most [chunkSizeBytes], and
 * converts them via [PcmAudioConverter] into [BoundedExportPlan.targetConfig] if needed (issue #194).
 */
class BoundedExportReader(
    private val plan: BoundedExportPlan,
    private val readSinceProvider: (cursor: Long, maxBytes: Int) -> ReadSinceResult?,
    private val chunkSizeBytes: Int,
    // Issue #385: only consulted to time-stamp a CursorLapped exception's
    // elapsedMillisSinceDrainStart, so a fake clock in tests never needs to be wired unless a test
    // actually asserts on that field.
    private val clock: () -> Long = System::currentTimeMillis,
) : PayloadChunkSource {

    private var segmentIndex = 0
    private var cursorInSegment: Long = plan.segments.firstOrNull()?.let { segmentStart(it) } ?: 0L
    private var remainingInSegment: Long = plan.segments.firstOrNull()?.length ?: 0L
    private var lastChunk: ByteArray? = null
    private var currentConverter: PcmAudioConverter? = null
    private var lastSegmentIndex = -1
    private var pendingFlushedBytes: ByteArray? = null
    private val drainStartMillis: Long = clock()
    // Cumulative bytes successfully read from the ring buffer across the whole drain so far (not
    // reset per segment) -- see CursorLapped's doc for why this is tracked.
    private var drainOffsetBytes: Long = 0L
    private var endOfStreamSeen = false
    private val plannedRawBytes = plan.segments.sumOf { segment ->
        if (segment is PlanSegment.Raw) segment.length else 0L
    }

    /** A converted output length is an estimate; source completeness is byte-exact. */
    fun verifyComplete() {
        check(endOfStreamSeen && segmentIndex == plan.segments.size &&
            drainOffsetBytes == plannedRawBytes) {
            "Incomplete planned PCM source: read $drainOffsetBytes of $plannedRawBytes bytes"
        }
    }

    init {
        require(chunkSizeBytes > 0) { "chunkSizeBytes must be positive, was $chunkSizeBytes" }
    }

    override fun nextChunk(): ByteArray? {
        zeroLastChunk()

        val pending = pendingFlushedBytes
        if (pending != null && pending.isNotEmpty()) {
            pendingFlushedBytes = null
            lastChunk = pending
            return pending
        }

        while (segmentIndex < plan.segments.size) {
            if (remainingInSegment <= 0L) {
                val flushed = currentConverter?.flush()
                currentConverter = null
                segmentIndex++
                if (segmentIndex < plan.segments.size) {
                    val next = plan.segments[segmentIndex]
                    cursorInSegment = segmentStart(next)
                    remainingInSegment = next.length
                }
                if (flushed != null && flushed.isNotEmpty()) {
                    lastChunk = flushed
                    return flushed
                }
                continue
            }
            if (segmentIndex != lastSegmentIndex) {
                lastSegmentIndex = segmentIndex
                val seg = plan.segments[segmentIndex]
                currentConverter = if (seg is PlanSegment.Raw && (seg.config.sampleRateHz != plan.targetConfig.sampleRateHz || seg.config.channelCount != plan.targetConfig.channelCount)) {
                    PcmAudioConverter(seg.config, plan.targetConfig)
                } else {
                    null
                }
            }

            val take = minOf(remainingInSegment, chunkSizeBytes.toLong()).toInt()
            val rawChunk = when (val segment = plan.segments[segmentIndex]) {
                is PlanSegment.Raw -> {
                    val raw = readRawChunk(cursorInSegment, take)
                    if (raw.isEmpty()) {
                        segmentIndex++
                        if (segmentIndex < plan.segments.size) {
                            val next = plan.segments[segmentIndex]
                            cursorInSegment = segmentStart(next)
                            remainingInSegment = next.length
                        }
                        continue
                    }
                    raw
                }
                is PlanSegment.Silence -> ByteArray(take)
            }
            cursorInSegment += rawChunk.size
            remainingInSegment -= rawChunk.size

            val chunk = currentConverter?.convert(rawChunk) ?: rawChunk
            if (chunk.isEmpty()) {
                continue
            }
            lastChunk = chunk
            return chunk
        }

        val finalFlushed = currentConverter?.flush()
        currentConverter = null
        if (finalFlushed != null && finalFlushed.isNotEmpty()) {
            lastChunk = finalFlushed
            return finalFlushed
        }

        endOfStreamSeen = true
        return null
    }

    /** Zeroes any chunk this reader handed out that the caller can no longer need. */
    fun close() {
        zeroLastChunk()
    }

    private fun zeroLastChunk() {
        lastChunk?.let { java.util.Arrays.fill(it, 0) }
        lastChunk = null
    }

    private fun readRawChunk(cursor: Long, length: Int): ByteArray {
        when (val result = readSinceProvider(cursor, length)) {
            null -> throw BoundedExportDrainException.CaptureStopped(cursor)
            is ReadSinceResult.Lapped -> {
                throw BoundedExportDrainException.CursorLapped(
                    requestedCursor = result.requestedCursor,
                    oldestAvailableCursor = result.oldestAvailableCursor,
                    lostBytes = result.lostBytes,
                    segmentIndex = segmentIndex,
                    drainOffsetBytes = drainOffsetBytes,
                    elapsedMillisSinceDrainStart = clock() - drainStartMillis,
                )
            }
            is ReadSinceResult.StreamReset -> throw BoundedExportDrainException.StreamWasReset(
                result.requestedCursor,
                result.currentCursor,
            )
            is ReadSinceResult.Data -> {
                drainOffsetBytes += result.bytes.size
                return result.bytes
            }
        }
    }

    private fun segmentStart(segment: PlanSegment): Long = when (segment) {
        is PlanSegment.Raw -> segment.cursorStart
        is PlanSegment.Silence -> 0L
    }
}

