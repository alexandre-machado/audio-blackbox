package cc.machado.audioblackbox.measurement

/** Pure decision seam for the long-run stop guard; the runner supplies real readings. */
internal class MemoryMeasurementLongGuard(
    private val startMs: Long,
    private val nowMs: () -> Long,
    private val sample: () -> Sample,
    private val reclaim: () -> Unit,
) {
    data class Sample(
        val recording: Boolean,
        val systemAvailable: Long,
        val systemThreshold: Long,
        val systemLow: Boolean,
        val heapUsed: Long,
        val heapMax: Long,
        val batteryPercent: Int,
    )

    fun stopReason(cancelled: Boolean): String? {
        if (cancelled) return "cancelled"
        val current = sample()
        if (!current.recording) return "capture stopped"
        if (MemoryMeasurementPolicy.systemPressure(
                current.systemAvailable, current.systemThreshold, current.systemLow))
            return "system low memory or less than 64 MiB above threshold"
        if (current.batteryPercent < 20) return "battery below 20%"
        if (nowMs() - startMs >= MemoryMeasurementPolicy.LONG_LIMIT_MS) return "eight-hour limit"
        if (MemoryMeasurementPolicy.heapStop(current.heapUsed, current.heapMax)) {
            reclaim()
            val afterGc = sample()
            if (!afterGc.recording) return "capture stopped"
            if (MemoryMeasurementPolicy.systemPressure(
                    afterGc.systemAvailable, afterGc.systemThreshold, afterGc.systemLow))
                return "system low memory or less than 64 MiB above threshold"
            if (MemoryMeasurementPolicy.heapStop(afterGc.heapUsed, afterGc.heapMax))
                return "app heap headroom exhausted after GC"
        }
        return null
    }
}
