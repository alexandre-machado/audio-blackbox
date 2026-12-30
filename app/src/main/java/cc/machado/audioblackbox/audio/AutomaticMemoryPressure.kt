package cc.machado.audioblackbox.audio

/** Rechecks apparent heap pressure after collection, away from the capture thread. */
internal class AutomaticMemoryPressure {
    data class Assessment(
        val cutCeiling: Int,
        val growthCeiling: Int,
        val headroomCeiling: Int,
    )

    private var lastGcMs: Long? = null
    private var lastCleanSoftCeiling: Int? = null

    fun assess(nowMs: Long, currentBlocks: Int, initial: AutomaticMemoryPolicy.Ceilings,
        reclaimAndSample: () -> AutomaticMemoryPolicy.Ceilings): Assessment {
        var ceilings = initial
        val rawSoft = minOf(ceilings.heap, ceilings.play)
        if (rawSoft < currentBlocks - AutomaticMemoryPolicy.CUT_HYSTERESIS_BLOCKS &&
            (lastGcMs == null || nowMs - lastGcMs!! >= AutomaticMemoryPolicy.GC_MIN_INTERVAL_MS)) {
            ceilings = reclaimAndSample()
            lastGcMs = nowMs
            lastCleanSoftCeiling = minOf(ceilings.heap, ceilings.play)
        }
        // Samples between collections can include garbage that is immediately reclaimable.
        val softCut = maxOf(minOf(ceilings.heap, ceilings.play), lastCleanSoftCeiling ?: Int.MAX_VALUE)
        val cutCeiling = minOf(ceilings.system,
            if (softCut < currentBlocks - AutomaticMemoryPolicy.CUT_HYSTERESIS_BLOCKS) softCut else currentBlocks)
        return Assessment(cutCeiling, ceilings.binding, minOf(ceilings.system, softCut))
    }
}
