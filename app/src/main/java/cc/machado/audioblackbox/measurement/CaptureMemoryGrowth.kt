package cc.machado.audioblackbox.measurement

/** Upper bound on newly occupied PCM pages while a measurement is running. */
internal class CaptureMemoryGrowth(private val startCursor: Long?, capacityBytes: Int?) {
    private val emptyBytes = if (startCursor != null && capacityBytes != null && capacityBytes > 0)
        (capacityBytes.toLong() - startCursor.coerceAtLeast(0L)).coerceAtLeast(0L) else 0L

    fun bytesAt(cursor: Long?): Long = if (startCursor == null || cursor == null || cursor < startCursor)
        0L else (cursor - startCursor).coerceAtMost(emptyBytes)

    fun returnTarget(baseline: Long, peak: Long, cursor: Long?): Long {
        val growth = bytesAt(cursor)
        return baseline + growth + (peak - baseline - growth).coerceAtLeast(0L) / 10L
    }
}
