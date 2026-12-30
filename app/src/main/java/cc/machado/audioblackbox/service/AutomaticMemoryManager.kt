package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.audio.AutomaticBufferSnapshot
import cc.machado.audioblackbox.audio.AutomaticCutWarning
import cc.machado.audioblackbox.audio.AutomaticMemoryGovernor
import cc.machado.audioblackbox.audio.AutomaticMemoryPolicy
import cc.machado.audioblackbox.audio.AutomaticMemoryPressure
import cc.machado.audioblackbox.audio.BlockDropResult
import cc.machado.audioblackbox.audio.ResizeOutcome

/** The service's real management cycle, with device and engine operations supplied at the edge. */
internal class AutomaticMemoryManager(private val port: Port) {
    interface Port {
        fun snapshot(): AutomaticBufferSnapshot?
        fun bytesPerSecond(): Int
        fun ceilings(existingBytes: Long): AutomaticMemoryPolicy.Ceilings
        fun reclaim()
        fun measurementRunning(): Boolean
        /** Returns only after the measurement's load has been released. */
        fun cancelMeasurementAndAwaitRelease(): Boolean
        fun grow(blocks: Int): ResizeOutcome?
        fun cut(): BlockDropResult?
        fun publishWarning(visible: Boolean)
        fun publishCapacity(minutes: Int)
    }

    data class CapacityObservation(val minutes: Int)

    private var governor: AutomaticMemoryGovernor? = null
    private var minimumBlocks = 0
    private var pressure = AutomaticMemoryPressure()
    private var warning = AutomaticCutWarning()
    private var stableCeilingSinceMs: Long? = null
    private var reachedStableCeiling = false

    fun reset() {
        governor = null
        pressure = AutomaticMemoryPressure()
        warning = AutomaticCutWarning()
        stableCeilingSinceMs = null
        reachedStableCeiling = false
    }

    /** Called on the service's management dispatcher, never on the capture thread. */
    fun manageAutomaticMemory(forcePressure: Boolean, nowMs: Long): CapacityObservation? {
        val before = port.snapshot() ?: run {
            reset()
            return null
        }
        val block = AutomaticMemoryPolicy.BLOCK_BYTES
        val beforeBlocks = blocksFor(before.capacityBytes, block)
        val measuring = port.measurementRunning()
        val firstCeilings = port.ceilings(before.allocatedBytes)
        if (measuring) {
            // The measurement owns temporary memory. Its own load must not become a reason to
            // delete audio. System RAM is checked even during a long measurement.
            if (!forcePressure && firstCeilings.system >= beforeBlocks) return null
            if (!port.cancelMeasurementAndAwaitRelease()) return null
            port.reclaim()
        }

        val snapshot = port.snapshot() ?: return null
        val bytesPerSecond = port.bytesPerSecond()
        val minimum = AutomaticMemoryPolicy.minimumBlocks(bytesPerSecond)
        val current = blocksFor(snapshot.capacityBytes, block)
        // A quality switch can complete between snapshot() and bytesPerSecond(). Hold until a
        // consistent next sample instead of feeding a transient below-floor value to the governor.
        if (current < minimum) return null
        val initial = if (measuring) port.ceilings(snapshot.allocatedBytes) else firstCeilings
        val assessment = pressure.assess(nowMs, current, initial) {
            port.reclaim()
            port.ceilings(snapshot.allocatedBytes)
        }
        val activeGovernor = if (governor == null || minimumBlocks != minimum) {
            minimumBlocks = minimum
            AutomaticMemoryGovernor(minimum).also { governor = it }
        } else checkNotNull(governor)
        // A callback during a measurement is reassessed after its load is gone. If that removed
        // the pressure, the callback alone must not force a gratuitous one-block audio cut.
        val forceOneBlock = forcePressure && !measuring
        val pressureCeiling = if (forceOneBlock && current > minimum)
            minOf(assessment.cutCeiling, current - 1) else assessment.cutCeiling
        val decision = activeGovernor.tick(nowMs, current,
            if (pressureCeiling < current) pressureCeiling else maxOf(current, assessment.growthCeiling),
            snapshot.bufferedBytes)
        var lostAudio = false
        when (decision) {
            is AutomaticMemoryGovernor.Decision.Grow -> {
                if (port.grow(decision.blocks) !is ResizeOutcome.Applied) activeGovernor.allocationRefused()
            }
            is AutomaticMemoryGovernor.Decision.Trim, AutomaticMemoryGovernor.Decision.FloorUnsafe -> {
                val target = if (decision is AutomaticMemoryGovernor.Decision.Trim) decision.blocks else minimum
                while (true) {
                    val live = port.snapshot() ?: break
                    if (blocksFor(live.capacityBytes, block) <= target) break
                    val dropped = port.cut() ?: break
                    if (dropped.freedBytes == 0) break // Save still owns an unread window.
                    warning.recordCut(dropped.lostAudioBytes)
                    lostAudio = lostAudio || dropped.lostAudioBytes > 0
                }
            }
            AutomaticMemoryGovernor.Decision.Hold -> Unit
        }
        port.publishWarning(warning.update(nowMs, assessment.headroomCeiling, current, forceOneBlock))
        val after = port.snapshot() ?: return null
        val minutes = maxOf(AutomaticMemoryPolicy.MIN_MINUTES,
            after.capacityBytes.toLong().div(bytesPerSecond.toLong() * 60L).toInt())
        port.publishCapacity(minutes)

        // The initial five-minute capacity is not a historical minimum. Start recording extrema
        // only after the first stable ceiling; a real cut counts immediately, even before that.
        if (lostAudio) return CapacityObservation(minutes)
        if (measuring) return null
        val atCeiling = blocksFor(after.capacityBytes, block) >= assessment.growthCeiling &&
            assessment.growthCeiling >= minimum
        if (atCeiling) {
            val since = stableCeilingSinceMs ?: nowMs.also { stableCeilingSinceMs = it }
            if (nowMs - since >= AutomaticMemoryPolicy.GROWTH_STABLE_MS) reachedStableCeiling = true
        } else stableCeilingSinceMs = null
        return if (reachedStableCeiling) CapacityObservation(minutes) else null
    }

    private fun blocksFor(bytes: Int, block: Int): Int =
        ((bytes.toLong() + block - 1L) / block).toInt()
}
