package cc.machado.audioblackbox.audio

/** Test-version automatic PCM retention limits. All adjustable safety numbers live here. */
internal object AutomaticMemoryPolicy {
    const val BLOCK_BYTES = RingBuffer.DEFAULT_CHUNK_SIZE_BYTES
    const val MIN_MINUTES = 5
    const val POLL_MS = 5_000L
    const val GROWTH_STABLE_MS = 30_000L
    const val AVAILABLE_FRACTION = 0.50
    const val PLAY_FRACTION = 0.50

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
    fun ceilingBlocks(
        maxHeapBytes: Long,
        usedHeapBytes: Long,
        existingBufferBytes: Long,
        availableSystemBytes: Long,
        totalRamBytes: Long,
    ): Int {
        val boundary = 2L * BLOCK_BYTES
        val heap = ((maxHeapBytes * DeviceMemoryBudget.SAFE_HEAP_UTILISATION).toLong() -
            usedHeapBytes + existingBufferBytes - boundary).coerceAtLeast(0L)
        val system = (availableSystemBytes * AVAILABLE_FRACTION).toLong() +
            existingBufferBytes - boundary
        val play = (playBackgroundLimitBytes(totalRamBytes) * PLAY_FRACTION).toLong() -
            usedHeapBytes + existingBufferBytes
        val backing = minOf(heap, system, play).coerceAtLeast(0L) /
            DeviceMemoryBudget.PEAK_TO_BACKING_RATIO
        return (backing.toLong().coerceAtMost(Int.MAX_VALUE.toLong()) / BLOCK_BYTES).toInt()
    }

    /** A five-minute floor is mandatory; if it cannot fit, automatic mode must not start. */
    fun admissibleCeilingBlocks(bytesPerSecond: Int, calculatedBlocks: Int): Int? =
        calculatedBlocks.takeIf { it >= minimumBlocks(bytesPerSecond) }
}
