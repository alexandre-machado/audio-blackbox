package cc.machado.audioblackbox.audio

/** Decisions only; the service performs allocations and cuts on its management dispatcher. */
internal class AutomaticMemoryGovernor(private val minimumBlocks: Int) {
    sealed interface Decision {
        data object Hold : Decision
        data class Grow(val blocks: Int) : Decision
        data class Trim(val blocks: Int) : Decision
        data object FloorUnsafe : Decision
    }

    private var stableSinceMs: Long? = null

    fun tick(nowMs: Long, currentBlocks: Int, ceilingBlocks: Int, bufferedBytes: Long): Decision {
        // A quality switch can finish between the service's capacity and format reads.
        // The next poll sees the new buffer; this interim sample must not crash the service.
        if (currentBlocks < minimumBlocks) return Decision.Hold
        if (ceilingBlocks < minimumBlocks) {
            stableSinceMs = null
            return Decision.FloorUnsafe
        }
        if (ceilingBlocks < currentBlocks) {
            stableSinceMs = null
            return Decision.Trim(ceilingBlocks)
        }
        if (ceilingBlocks == currentBlocks) {
            stableSinceMs = null
            return Decision.Hold
        }
        val stableSince = stableSinceMs ?: nowMs.also { stableSinceMs = it }
        val nearlyFull = bufferedBytes >= (currentBlocks - 1L) * AutomaticMemoryPolicy.BLOCK_BYTES
        return if (nearlyFull && nowMs - stableSince >= AutomaticMemoryPolicy.GROWTH_STABLE_MS)
            Decision.Grow(currentBlocks + 1) else Decision.Hold
    }

    fun allocationRefused() { stableSinceMs = null }
}
