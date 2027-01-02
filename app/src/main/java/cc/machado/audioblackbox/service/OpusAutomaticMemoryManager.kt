package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.audio.AutomaticCutWarning
import cc.machado.audioblackbox.audio.AutomaticMemoryPolicy
import cc.machado.audioblackbox.audio.AutomaticMemoryPressure
import cc.machado.audioblackbox.audio.OpusMemorySession

/** Automatic memory management cycle for compressed Opus sessions, matching PCM safety rules. */
internal class OpusAutomaticMemoryManager(private val port: Port) {
    interface Port {
        fun session(): OpusMemorySession?
        fun ceilings(existingBytes: Long): AutomaticMemoryPolicy.Ceilings
        fun reclaim()
        fun measurementRunning(): Boolean
        /** Returns only after the measurement's load has been released. */
        fun cancelMeasurementAndAwaitRelease(): Boolean
        fun publishWarning(visible: Boolean)
        fun publishCapacity(minutes: Int)
        fun notifyMemoryCut()
    }

    private var activeSession: OpusMemorySession? = null
    private var pressure = AutomaticMemoryPressure()
    private var warning = AutomaticCutWarning()
    private var stableCeilingSinceMs: Long? = null
    private var reachedStableCeiling = false

    fun reset() {
        activeSession = null
        pressure = AutomaticMemoryPressure()
        warning = AutomaticCutWarning()
        stableCeilingSinceMs = null
        reachedStableCeiling = false
    }

    /** Called on the service's management dispatcher, never on the capture thread. */
    fun manageAutomaticMemory(forcePressure: Boolean, nowMs: Long): AutomaticMemoryManager.CapacityObservation? {
        val session = port.session() ?: run {
            reset()
            return null
        }
        if (activeSession !== session) {
            reset()
            activeSession = session
        }
        val block = AutomaticMemoryPolicy.BLOCK_BYTES
        val currentTotalBytes = session.currentTotalCeilingBytes
        val currentBlocks = blocksFor(currentTotalBytes, block)
        val measuring = port.measurementRunning()
        val firstCeilings = port.ceilings(session.totalBudgetedBytes)
        if (measuring) {
            // The measurement owns temporary memory. Its own load must not become a reason to
            // delete audio. System RAM is checked even during a long measurement.
            if (!forcePressure && firstCeilings.system >= currentBlocks) return null
            if (!port.cancelMeasurementAndAwaitRelease()) return null
            port.reclaim()
        }

        val live = port.session() ?: return null
        if (live !== session) return null
        val initial = if (measuring) port.ceilings(live.totalBudgetedBytes) else firstCeilings
        val floorBytes = OpusMemorySession.minimumAutomaticTotalBudget(live.profile.config)
        val maxBytes = OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES
        val liveTotalBytes = live.currentTotalCeilingBytes
        val liveBlocks = blocksFor(liveTotalBytes, block)
        val assessment = pressure.assess(nowMs, liveBlocks, initial) {
            port.reclaim()
            port.ceilings(live.totalBudgetedBytes)
        }

        // A callback during a measurement is reassessed after its load is gone. If that removed
        // the pressure, the callback alone must not force a gratuitous cut.
        val forceOneBlock = forcePressure && !measuring
        val pressureBlocks = if (forceOneBlock && liveTotalBytes > floorBytes)
            minOf(assessment.cutCeiling, (liveBlocks - 1).coerceAtLeast(0))
        else assessment.cutCeiling
        val pressureTargetBytes = (pressureBlocks.toLong() * block).coerceIn(floorBytes, maxBytes)
        val growthTargetBytes = (assessment.growthCeiling.toLong() * block).coerceIn(floorBytes, maxBytes)
        val targetBytes = when {
            pressureTargetBytes < liveTotalBytes -> pressureTargetBytes
            growthTargetBytes > liveTotalBytes -> growthTargetBytes
            else -> liveTotalBytes
        }
        val shrinking = targetBytes < liveTotalBytes
        // Audio already saved is no longer offered to the user, so dropping it loses nothing.
        val firstAudibleBefore = live.minimumAudibleSample48k
        val adjustment = live.adjustTotalCeiling(targetBytes, underPressure = shrinking)
        val lostAudio = adjustment.cut != null && live.minimumAudibleSample48k > firstAudibleBefore
        if (lostAudio) {
            warning.recordCut(1)
            port.notifyMemoryCut()
        }
        // A format switch may have replaced the session meanwhile: its capacity is the new one's.
        if (port.session() !== live) return null
        val afterTotalBytes = live.currentTotalCeilingBytes
        val afterBlocks = blocksFor(afterTotalBytes, block)
        port.publishWarning(warning.update(nowMs, assessment.headroomCeiling, afterBlocks, forceOneBlock))
        val minutes = live.capacityMinutes
        port.publishCapacity(minutes)

        // Start recording 7-day history only after a stable ceiling; a real cut counts immediately.
        if (lostAudio) return AutomaticMemoryManager.CapacityObservation(minutes)
        if (measuring) return null
        val atCeiling = afterTotalBytes >= growthTargetBytes &&
            assessment.growthCeiling.toLong() * block >= floorBytes
        if (atCeiling) {
            val since = stableCeilingSinceMs ?: nowMs.also { stableCeilingSinceMs = it }
            if (nowMs - since >= AutomaticMemoryPolicy.GROWTH_STABLE_MS) reachedStableCeiling = true
        } else stableCeilingSinceMs = null
        return if (reachedStableCeiling) AutomaticMemoryManager.CapacityObservation(minutes) else null
    }

    private fun blocksFor(bytes: Long, block: Int): Int =
        ((bytes + block - 1L) / block).toInt()
}
