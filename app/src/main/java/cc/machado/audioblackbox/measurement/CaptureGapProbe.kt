package cc.machado.audioblackbox.measurement

/** Read-only estimate from the real write cursor and monotonic time; pauses reset the baseline. */
internal class CaptureGapProbe {
    data class Result(
        val measured: Boolean,
        val estimatedMissingMs: Long,
        val maximumLagMs: Long,
        val longestStallMs: Long,
    )

    private var previousTimeMs: Long? = null
    private var previousCursor: Long? = null
    private var previousRate = 0
    private var lastAdvanceMs: Long? = null
    private var deficitBytes = 0L
    private var completedMissingMs = 0L
    private var maximumLagMs = 0L
    private var longestStallMs = 0L
    private var measured = false

    @Synchronized fun sample(recording: Boolean, cursor: Long?, timeMs: Long, bytesPerSecond: Int) {
        if (!recording || cursor == null || bytesPerSecond <= 0) {
            closeSegment()
            return
        }
        val previousTime = previousTimeMs
        val oldCursor = previousCursor
        if (previousTime == null || oldCursor == null || bytesPerSecond != previousRate ||
            cursor < oldCursor || timeMs <= previousTime) {
            closeSegment()
            previousTimeMs = timeMs
            previousCursor = cursor
            previousRate = bytesPerSecond
            lastAdvanceMs = timeMs
            return
        }
        val elapsedMs = timeMs - previousTime
        val expectedBytes = elapsedMs * bytesPerSecond / 1000
        val writtenBytes = cursor - oldCursor
        deficitBytes = (deficitBytes + expectedBytes - writtenBytes).coerceAtLeast(0L)
        maximumLagMs = maxOf(maximumLagMs, deficitBytes * 1000 / bytesPerSecond)
        if (writtenBytes > 0) {
            lastAdvanceMs?.let { longestStallMs = maxOf(longestStallMs, timeMs - it) }
            lastAdvanceMs = timeMs
        } else {
            lastAdvanceMs?.let { longestStallMs = maxOf(longestStallMs, timeMs - it) }
        }
        measured = true
        previousTimeMs = timeMs
        previousCursor = cursor
    }

    @Synchronized fun result(): Result = Result(
        measured = measured,
        estimatedMissingMs = completedMissingMs +
            if (previousRate > 0) deficitBytes * 1000 / previousRate else 0L,
        maximumLagMs = maximumLagMs,
        longestStallMs = longestStallMs,
    )

    private fun closeSegment() {
        if (previousRate > 0) completedMissingMs += deficitBytes * 1000 / previousRate
        deficitBytes = 0L
        previousTimeMs = null
        previousCursor = null
        previousRate = 0
        lastAdvanceMs = null
    }
}
