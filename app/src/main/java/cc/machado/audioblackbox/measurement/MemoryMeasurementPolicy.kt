package cc.machado.audioblackbox.measurement

internal object MemoryMeasurementPolicy {
    const val CHUNK_BYTES = 1024 * 1024
    const val SHORT_LIMIT_MS = 10 * 60 * 1000L
    const val LONG_LIMIT_MS = 8 * 60 * 60 * 1000L

    // Leave two chunks for the allocator and never exceed the existing 85% heap rule.
    fun additionalChunks(maxHeap: Long, usedHeap: Long, availableSystem: Long): Int {
        val heapRoom = (maxHeap * 85 / 100 - usedHeap - 2L * CHUNK_BYTES).coerceAtLeast(0L)
        val systemRoom = (availableSystem - 2L * CHUNK_BYTES).coerceAtLeast(0L)
        return (minOf(heapRoom, systemRoom) / CHUNK_BYTES).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun median(values: List<Long>): Long? = values.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }

    fun shouldStop(elapsedMs: Long, limitMs: Long, batteryPercent: Int, cancelled: Boolean): Boolean =
        cancelled || elapsedMs >= limitMs || batteryPercent < 20
}
