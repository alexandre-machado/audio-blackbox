package cc.machado.audioblackbox.audio

import java.util.Arrays
import java.util.concurrent.TimeUnit

/** Preallocated PCM handoff. The capture path only copies into an empty slot under this lock. */
internal class OpusPcmQueue(
    private val config: AudioConfig,
    private val slotBytes: Int = 4096,
    capacityBytes: Int = DEFAULT_CAPACITY_BYTES,
) {
    enum class OfferResult { ADDED, FULL, FINISHING, CLOSED, FAILED, FINISHED, DISCARDED }
    private enum class Admission { OPEN, FINISHING, CLOSED, FAILED, FINISHED, DISCARDED }
    data class Boundary(val captureEndSample48k: Long, val acceptedEndSample48k: Long)
    init {
        require(slotBytes > 0 && slotBytes % config.bytesPerFrame == 0)
        require(capacityBytes >= slotBytes && capacityBytes % slotBytes == 0)
    }

    internal class Slot(val bytes: ByteArray) {
        var length = 0
        var startSample48k = 0L
        var endSample48k = 0L
        var audioEndSample48k = 0L
        var captureEndNanos = 0L
    }
    internal class PendingPcm(val bytes: ByteArray, val startSample48k: Long,
        val endSample48k: Long) {
        override fun toString(): String = "PendingPcm(size=${bytes.size}, start=$startSample48k, end=$endSample48k)"
    }

    private val lock = java.lang.Object()
    private val slots = Array(capacityBytes / slotBytes) { Slot(ByteArray(slotBytes)) }
    private var head = 0
    private var count = 0
    private var submitted = 0
    private var capturedFrames = 0L
    private var captureGapSamples48k = 0L
    private val explicitGapStarts = LongArray(32)
    private val explicitGapEnds = LongArray(32)
    private val explicitGapReasons = arrayOfNulls<OpusPacketBlockStore.GapReason>(32)
    private var explicitGapHead = 0
    private var explicitGapCount = 0
    private var acceptedFrames = 0L
    private var lastAcceptedEnd48k = 0L
    private var admission = Admission.OPEN

    val maxPcmBytes: Int = capacityBytes
    val pendingPcmBytes: Int get() = synchronized(lock) {
        (0 until count).sumOf { slots[(head + it) % slots.size].length }
    }
    val pendingFrames: Long get() = synchronized(lock) {
        (0 until count).sumOf { slots[(head + it) % slots.size].length / config.bytesPerFrame.toLong() }
    }
    val lastCaptureSample48k: Long get() = synchronized(lock) { captureEnd48k() }
    val acceptedCaptureEndSample48k: Long get() = synchronized(lock) { lastAcceptedEnd48k }
    val trailingGapSamples48k: Long get() = synchronized(lock) {
        captureEnd48k() - lastAcceptedEnd48k
    }
    fun unacceptedTailEnd(afterProcessedSample48k: Long): Long? = synchronized(lock) {
        val end = captureEnd48k()
        if (lastAcceptedEnd48k <= afterProcessedSample48k && end > afterProcessedSample48k) end else null
    }

    /** Recovery after worker failure; each lock hold copies at most one 4 KiB slot. */
    fun snapshotPending(): List<PendingPcm> {
        val initialCount = synchronized(lock) { count }
        return List(initialCount) { index ->
            synchronized(lock) {
                val slot = slots[(head + index) % slots.size]
                PendingPcm(slot.bytes.copyOf(slot.length), slot.startSample48k, slot.endSample48k)
            }
        }
    }

    /** Atomic admission: a large read is split; a full queue refuses the entire capture interval. */
    fun offer(source: ByteArray, offset: Int, length: Int, captureEndNanos: Long): OfferResult {
        require(length > 0 && length % config.bytesPerFrame == 0)
        require(offset >= 0 && offset <= source.size - length)
        synchronized(lock) {
            if (admission != Admission.OPEN) return when (admission) {
                Admission.FINISHING -> OfferResult.FINISHING
                Admission.CLOSED -> OfferResult.CLOSED
                Admission.FAILED -> OfferResult.FAILED
                Admission.FINISHED -> OfferResult.FINISHED
                Admission.DISCARDED -> OfferResult.DISCARDED
                Admission.OPEN -> error("unreachable")
            }
            val startFrame = capturedFrames
            val start = captureEnd48k()
            val coalescingTail = if (count > submitted) slots[(head + count - 1) % slots.size]
                .takeIf { it.endSample48k == start && it.length < slotBytes }
                else null
            val tailSpace = coalescingTail?.let { slotBytes - it.length } ?: 0
            val remainingAfterTail = (length - tailSpace).coerceAtLeast(0)
            val newSlots = (remainingAfterTail.toLong() + slotBytes - 1) / slotBytes
            capturedFrames += length / config.bytesPerFrame
            if (newSlots > slots.size - count) {
                lock.notifyAll()
                return OfferResult.FULL
            }
            var copied = 0
            if (coalescingTail != null) {
                val size = minOf(length, tailSpace)
                System.arraycopy(source, offset, coalescingTail.bytes, coalescingTail.length, size)
                coalescingTail.length += size
                copied += size
                acceptedFrames += size / config.bytesPerFrame
                coalescingTail.endSample48k = captureSample48k(startFrame + copied / config.bytesPerFrame)
                coalescingTail.audioEndSample48k = to48k(acceptedFrames)
                coalescingTail.captureEndNanos = captureEndNanos -
                    (length - copied).toLong() / config.bytesPerFrame * 1_000_000_000L / config.sampleRateHz
            }
            while (copied < length) {
                val slot = slots[(head + count) % slots.size]
                val size = minOf(slotBytes, length - copied)
                System.arraycopy(source, offset + copied, slot.bytes, 0, size)
                slot.length = size
                slot.startSample48k = captureSample48k(startFrame + copied / config.bytesPerFrame)
                copied += size
                slot.endSample48k = captureSample48k(startFrame + copied / config.bytesPerFrame)
                acceptedFrames += size / config.bytesPerFrame
                slot.audioEndSample48k = to48k(acceptedFrames)
                slot.captureEndNanos = captureEndNanos -
                    (length - copied).toLong() / config.bytesPerFrame * 1_000_000_000L / config.sampleRateHz
                count++
            }
            lastAcceptedEnd48k = captureEnd48k()
            lock.notifyAll()
            return OfferResult.ADDED
        }
    }

    /** Account for microphone downtime without inventing PCM or blocking the capture thread. */
    fun offerGap(durationSamples48k: Long, reason: OpusPacketBlockStore.GapReason): Boolean = synchronized(lock) {
        if (durationSamples48k < 0 || admission != Admission.OPEN) return@synchronized false
        if (durationSamples48k == 0L) return@synchronized true
        if (explicitGapCount == explicitGapReasons.size) return@synchronized false
        val index = (explicitGapHead + explicitGapCount) % explicitGapReasons.size
        explicitGapStarts[index] = captureEnd48k()
        captureGapSamples48k += durationSamples48k
        explicitGapEnds[index] = captureEnd48k()
        explicitGapReasons[index] = reason
        explicitGapCount++
        lock.notifyAll()
        true
    }

    /** Resolve one exact missing interval without confusing it with queue overflow. */
    fun reasonForGap(startSample48k: Long, endSample48k: Long): OpusPacketBlockStore.GapReason = synchronized(lock) {
        while (explicitGapCount > 0) {
            val index = explicitGapHead
            if (explicitGapEnds[index] > endSample48k) break
            val matches = explicitGapStarts[index] == startSample48k &&
                explicitGapEnds[index] == endSample48k
            val reason = explicitGapReasons[index]
            explicitGapReasons[index] = null
            explicitGapHead = (explicitGapHead + 1) % explicitGapReasons.size
            explicitGapCount--
            if (matches && reason != null) return@synchronized reason
        }
        OpusPacketBlockStore.GapReason.PACKET_REFUSED
    }

    /** The same lock as offer fixes the last frame admitted to this encoder session. */
    fun sealForFinish(): Boundary = synchronized(lock) {
        if (admission == Admission.OPEN) admission = Admission.FINISHING
        lock.notifyAll()
        Boundary(captureEnd48k(), lastAcceptedEnd48k)
    }

    fun stopAdmission(reason: OfferResult): Boundary = synchronized(lock) {
        if (admission != Admission.DISCARDED) admission = when (reason) {
            OfferResult.CLOSED -> Admission.CLOSED
            OfferResult.FAILED -> Admission.FAILED
            OfferResult.FINISHED -> Admission.FINISHED
            OfferResult.DISCARDED -> Admission.DISCARDED
            else -> error("invalid terminal admission state")
        }
        lock.notifyAll()
        Boundary(captureEnd48k(), lastAcceptedEnd48k)
    }

    /** The slot stays occupied until matching encoded packets have reached the store. */
    fun nextUnsubmitted(): Slot? = synchronized(lock) {
        if (submitted == count) null else slots[(head + submitted++) % slots.size]
    }

    fun oldestSubmittedCaptureEndNanos(): Long? = synchronized(lock) {
        if (submitted == 0) null else slots[head].captureEndNanos
    }

    fun releaseThrough(audioSample48k: Long) = synchronized(lock) {
        while (submitted > 0 && slots[head].audioEndSample48k <= audioSample48k) {
            val slot = slots[head]
            Arrays.fill(slot.bytes, 0, slot.length, 0.toByte())
            slot.length = 0
            head = (head + 1) % slots.size
            count--
            submitted--
        }
    }

    fun allSubmitted(): Boolean = synchronized(lock) { submitted == count }
    fun isEmpty(): Boolean = synchronized(lock) { count == 0 }
    fun hasUnsubmitted(): Boolean = synchronized(lock) { submitted < count }

    /** Release the queue lock while the codec waits for input or a pinned reader. */
    fun awaitWork(timeoutMillis: Long) = synchronized(lock) { lock.wait(timeoutMillis) }

    /** Reader lag must wait a full retry interval even while capture keeps offering PCM. */
    fun awaitReaderRetry(timeoutMillis: Long) = synchronized(lock) {
        val started = System.nanoTime()
        val interval = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (admission != Admission.CLOSED && admission != Admission.DISCARDED) {
            val remaining = interval - (System.nanoTime() - started)
            if (remaining <= 0) break
            TimeUnit.NANOSECONDS.timedWait(lock, remaining)
        }
    }

    /** Only after worker termination. A failed codec deliberately leaves PCM inspectable. */
    fun clear() = synchronized(lock) {
        slots.forEach { Arrays.fill(it.bytes, 0); it.length = 0 }
        head = 0; count = 0; submitted = 0
        capturedFrames = 0; captureGapSamples48k = 0; acceptedFrames = 0; lastAcceptedEnd48k = 0
        explicitGapReasons.fill(null); explicitGapHead = 0; explicitGapCount = 0
        admission = Admission.DISCARDED
        lock.notifyAll()
    }

    fun wake() = synchronized(lock) { lock.notifyAll() }

    private fun to48k(frames: Long): Long = frames * 48_000L / config.sampleRateHz
    private fun captureSample48k(frames: Long): Long = to48k(frames) + captureGapSamples48k
    private fun captureEnd48k(): Long = captureSample48k(capturedFrames)

    companion object { const val DEFAULT_CAPACITY_BYTES = 512 * 1024 }
}
