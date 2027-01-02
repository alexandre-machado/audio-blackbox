package cc.machado.audioblackbox.audio

data class AutomaticBufferSnapshot(
    val capacityBytes: Int,
    val bufferedBytes: Long,
    val allocatedBytes: Long,
)

/** Test-version automatic PCM retention limits. All adjustable safety numbers live here. */
internal object AutomaticMemoryPolicy {
    const val BLOCK_BYTES = RingBuffer.DEFAULT_CHUNK_SIZE_BYTES
    const val MIN_MINUTES = 5
    const val POLL_MS = 5_000L
    const val GROWTH_STABLE_MS = 30_000L
    const val GC_MIN_INTERVAL_MS = 60_000L
    const val CUT_HYSTERESIS_BLOCKS = 4
    const val WARNING_STABLE_MS = 30_000L
    const val AVAILABLE_FRACTION = 0.50
    const val PLAY_FRACTION = 0.50

    fun enabledForBuild(requested: Boolean, testBuild: Boolean): Boolean = requested && testBuild

    private const val GIB = 1024L * 1024L * 1024L
    private const val MIB = 1024L * 1024L

    fun minimumBlocks(bytesPerSecond: Int): Int =
        ((bytesPerSecond.toLong() * MIN_MINUTES * 60L + BLOCK_BYTES - 1) / BLOCK_BYTES).toInt()

    /** Conservative background memory band from the Play table in the approved study. */
    fun playBackgroundLimitBytes(totalRamBytes: Long): Long = when {
        totalRamBytes <= 4L * GIB -> 1L * GIB
        totalRamBytes <= 6L * GIB -> 1_280L * MIB
        totalRamBytes <= 8L * GIB -> 1_536L * MIB
        totalRamBytes <= 12L * GIB -> 1_792L * MIB
        else -> 2L * GIB
    }

    /** Existing backing is credited exactly once because it is already counted in used heap. */
    data class Ceilings(val heap: Int, val system: Int, val play: Int) {
        val binding: Int get() = minOf(heap, system, play)
    }

    fun ceilingBreakdown(
        maxHeapBytes: Long,
        usedHeapBytes: Long,
        existingBufferBytes: Long,
        availableSystemBytes: Long,
        totalRamBytes: Long,
    ): Ceilings {
        // The queued ring keeps one physical rollover block beyond its logical capacity.
        // Count it here as well as the two allocation guard blocks.
        val boundary = 3L * BLOCK_BYTES
        val heap = ((maxHeapBytes * DeviceMemoryBudget.SAFE_HEAP_UTILISATION).toLong() -
            usedHeapBytes + existingBufferBytes - boundary).coerceAtLeast(0L)
        val system = (availableSystemBytes * AVAILABLE_FRACTION).toLong() +
            existingBufferBytes - boundary
        val play = (playBackgroundLimitBytes(totalRamBytes) * PLAY_FRACTION).toLong() -
            usedHeapBytes + existingBufferBytes
        fun blocks(bytes: Long): Int {
            val backing = bytes.coerceAtLeast(0L) / DeviceMemoryBudget.PEAK_TO_BACKING_RATIO
            return (backing.toLong().coerceAtMost(Int.MAX_VALUE.toLong()) / BLOCK_BYTES).toInt()
        }
        return Ceilings(blocks(heap), blocks(system), blocks(play))
    }

    fun ceilingBlocks(maxHeapBytes: Long, usedHeapBytes: Long, existingBufferBytes: Long,
        availableSystemBytes: Long, totalRamBytes: Long): Int =
        ceilingBreakdown(maxHeapBytes, usedHeapBytes, existingBufferBytes,
            availableSystemBytes, totalRamBytes).binding

    /** A five-minute floor is mandatory; if it cannot fit, automatic mode must not start. */
    fun admissibleCeilingBlocks(bytesPerSecond: Int, calculatedBlocks: Int): Int? =
        calculatedBlocks.takeIf { it >= minimumBlocks(bytesPerSecond) }

    /** A just-stopped buffer can remain in the heap sample until collection runs. */
    fun admissionCeilingBlocks(bytesPerSecond: Int, sample: () -> Int, reclaim: () -> Unit): Int {
        val first = sample()
        if (first >= minimumBlocks(bytesPerSecond)) return first
        reclaim()
        return sample()
    }

    /** Opus automatic admission enforces its five-minute floor, reclaiming once on a dirty heap. */
    fun admissionCeilingBytes(
        minimumBytes: Long,
        maxBytes: Long,
        sample: () -> Long,
        reclaim: () -> Unit,
    ): Long {
        val first = sample().coerceIn(0L, maxBytes)
        if (first >= minimumBytes) return first
        reclaim()
        return sample().coerceIn(0L, maxBytes)
    }
}
