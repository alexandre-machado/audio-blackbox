package cc.machado.audioblackbox.audio

import java.util.Arrays

/** Preallocated PCM handoff. The capture path only copies into an empty slot under this lock. */
internal class OpusPcmQueue(
    private val config: AudioConfig,
    private val slotBytes: Int = 4096,
    capacityBytes: Int = DEFAULT_CAPACITY_BYTES,
) {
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
    private var acceptedFrames = 0L
    private var lastAcceptedEnd48k = 0L
    private var closed = false

    val maxPcmBytes: Int = capacityBytes
    val pendingPcmBytes: Int get() = synchronized(lock) {
        (0 until count).sumOf { slots[(head + it) % slots.size].length }
    }
    val pendingFrames: Long get() = synchronized(lock) {
        (0 until count).sumOf { slots[(head + it) % slots.size].length / config.bytesPerFrame.toLong() }
    }
    val lastCaptureSample48k: Long get() = synchronized(lock) { to48k(capturedFrames) }
    val trailingGapSamples48k: Long get() = synchronized(lock) {
        to48k(capturedFrames) - lastAcceptedEnd48k
    }
    fun unacceptedTailEnd(afterProcessedSample48k: Long): Long? = synchronized(lock) {
        val end = to48k(capturedFrames)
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

    /** False means that this exact capture interval was refused; the next accepted slot carries its gap. */
    fun offer(source: ByteArray, offset: Int, length: Int, captureEndNanos: Long): Boolean {
        require(length > 0 && length <= slotBytes && length % config.bytesPerFrame == 0)
        require(offset >= 0 && offset <= source.size - length)
        synchronized(lock) {
            val start = to48k(capturedFrames)
            capturedFrames += length / config.bytesPerFrame
            if (closed || count == slots.size) {
                lock.notifyAll()
                return false
            }
            val slot = slots[(head + count) % slots.size]
            System.arraycopy(source, offset, slot.bytes, 0, length)
            slot.length = length
            slot.startSample48k = start
            slot.endSample48k = to48k(capturedFrames)
            acceptedFrames += length / config.bytesPerFrame
            slot.audioEndSample48k = to48k(acceptedFrames)
            slot.captureEndNanos = captureEndNanos
            lastAcceptedEnd48k = slot.endSample48k
            count++
            lock.notifyAll()
            return true
        }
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

    fun awaitWork(timeoutMillis: Long) = synchronized(lock) {
        if (submitted == count && !closed) lock.wait(timeoutMillis)
    }

    /** Only after worker termination. A failed codec deliberately leaves PCM inspectable. */
    fun clear() = synchronized(lock) {
        slots.forEach { Arrays.fill(it.bytes, 0); it.length = 0 }
        head = 0; count = 0; submitted = 0
        capturedFrames = 0; acceptedFrames = 0; lastAcceptedEnd48k = 0
        closed = true
        lock.notifyAll()
    }

    fun wake() = synchronized(lock) { lock.notifyAll() }

    private fun to48k(frames: Long): Long = frames * 48_000L / config.sampleRateHz

    companion object { const val DEFAULT_CAPACITY_BYTES = 512 * 1024 }
}
