package cc.machado.audioblackbox.measurement

internal object MemoryMeasurementPolicy {
    const val CHUNK_BYTES = 1024 * 1024
    const val SHORT_LIMIT_MS = 10 * 60 * 1000L
    const val LONG_LIMIT_MS = 8 * 60 * 60 * 1000L
    const val RETURN_POLL_MS = 10L
    const val CAPTURE_POLL_MS = 100L
    const val BASELINE_WAIT_MS = 20_000L
    const val BASELINE_POLL_MS = 100L
    const val BASELINE_TOLERANCE_BYTES = 2L * CHUNK_BYTES
    const val MAX_LOAD_RETRIES = 2
    const val MIN_VALID_TRIALS_PER_GROUP = 2
    const val LONG_FILL_PERCENT = 75L
    const val LONG_STOP_PERCENT = 85L
    const val LONG_CHECK_MS = 2_000L
    const val LONG_LOG_MS = 5 * 60_000L
    const val SYSTEM_HEADROOM_BYTES = 64L * CHUNK_BYTES
    private const val MIN_RSS_RISE_PERCENT = 90L

    // Short loads target 85% of heap, long loads 75%, both with at most 85% of
    // available system RAM and another 64 MiB above Android's low-memory threshold.
    fun additionalChunks(maxHeap: Long, usedHeap: Long, availableSystem: Long, lowThreshold: Long,
                         heapTargetPercent: Long = 85L): Int {
        require(heapTargetPercent in 1..LONG_STOP_PERCENT)
        val heapRoom = (maxHeap * heapTargetPercent / 100 - usedHeap - 2L * CHUNK_BYTES).coerceAtLeast(0L)
        val systemRoom = minOf(
            availableSystem * 85 / 100,
            availableSystem - lowThreshold - SYSTEM_HEADROOM_BYTES,
        ).coerceAtLeast(0L)
        return (minOf(heapRoom, systemRoom) / CHUNK_BYTES).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun systemPressure(availableSystem: Long, lowThreshold: Long, lowMemory: Boolean): Boolean =
        lowMemory || availableSystem <= lowThreshold + SYSTEM_HEADROOM_BYTES

    fun nearBaseline(reference: Long, current: Long): Boolean =
        current <= reference + BASELINE_TOLERANCE_BYTES

    fun heapStop(usedHeap: Long, maxHeap: Long): Boolean =
        usedHeap + 2L * CHUNK_BYTES >= maxHeap * LONG_STOP_PERCENT / 100

    fun hasEnoughValidTrials(withoutGc: Int, withGc: Int): Boolean =
        withoutGc >= MIN_VALID_TRIALS_PER_GROUP && withGc >= MIN_VALID_TRIALS_PER_GROUP

    enum class LoadValidity { VALID, INSUFFICIENT_RSS_RISE, UNAVAILABLE }

    fun loadValidity(allocatedBytes: Long, baseline: Long?, peak: Long?): LoadValidity {
        if (allocatedBytes <= 0 || baseline == null || peak == null || baseline < 0 || peak < 0)
            return LoadValidity.UNAVAILABLE
        val rise = (peak - baseline).coerceAtLeast(0L)
        return if (rise * 100 >= allocatedBytes * MIN_RSS_RISE_PERCENT) LoadValidity.VALID
        else LoadValidity.INSUFFICIENT_RSS_RISE
    }

    fun risePercent(allocatedBytes: Long, baseline: Long?, peak: Long?): Long? =
        if (allocatedBytes <= 0 || baseline == null || peak == null || baseline < 0 || peak < 0) null
        else ((peak - baseline).coerceAtLeast(0L) * 100 / allocatedBytes)

    fun median(values: List<Long>): Long? = values.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }

    fun shouldStop(elapsedMs: Long, limitMs: Long, batteryPercent: Int, cancelled: Boolean): Boolean =
        cancelled || elapsedMs >= limitMs || batteryPercent < 20
}
