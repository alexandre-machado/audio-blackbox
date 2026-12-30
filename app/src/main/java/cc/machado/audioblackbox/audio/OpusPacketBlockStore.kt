package cc.machado.audioblackbox.audio

import android.os.SystemClock
import java.util.ArrayDeque
import java.util.Arrays

/**
 * Bounded packet index for the future off-capture-thread Opus worker; no capture wiring yet.
 * Page-rounded arrays and descriptor allowances count against [maxBytes]. Device RSS validation
 * remains necessary before the worker is enabled.
 */
internal class OpusPacketBlockStore(
    private val blockSizeBytes: Int = DEFAULT_BLOCK_BYTES,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val encoderDelaySamples48k: Int = 0,
    private val cutPreRollSamples48k: Int = 0,
    private val saveReserveBytes: Long = DEFAULT_SAVE_RESERVE_BYTES,
    private val allocationPageBytes: Int = DEFAULT_PAGE_BYTES,
    elapsedRealtimeAnchorNanos: Long = 0L,
    private val allocateBlock: (Int) -> ByteArray = { ByteArray(it) },
    private val nanoTime: () -> Long = SystemClock::elapsedRealtimeNanos,
    private val pinIdleTimeoutNanos: Long = DEFAULT_PIN_IDLE_TIMEOUT_NANOS,
) {
    var elapsedRealtimeAnchorNanos: Long = elapsedRealtimeAnchorNanos
        private set

    sealed class Item {
        abstract val sequence: Long
        abstract val startSample48k: Long
        abstract val endSample48k: Long

        class Packet(
            override val sequence: Long,
            override val startSample48k: Long,
            override val endSample48k: Long,
            val bytes: ByteArray,
            val segmentId: Long = 0L,
        ) : Item() {
            override fun toString(): String =
                "Packet(sequence=$sequence, startSample48k=$startSample48k, " +
                    "endSample48k=$endSample48k, size=${bytes.size}, segmentId=$segmentId)"
        }

        data class Gap(
            override val sequence: Long,
            override val startSample48k: Long,
            override val endSample48k: Long,
            val reason: GapReason,
        ) : Item()
    }

    enum class GapReason { PAUSE, INTERRUPTION, PACKET_REFUSED, MICROPHONE_RECREATED,
        ENCODER_PADDING }
    enum class AppendResult {
        ADDED, SAVE_READER_LAG, CAPACITY_EXHAUSTED, ALLOCATION_FAILED, PACKET_TOO_LARGE, SESSION_RESET,
    }

    data class Window(
        val sessionGeneration: Long,
        val firstSequence: Long,
        val nextSequence: Long,
        val decodeStartSample48k: Long,
        val audibleStartSample48k: Long,
        val endSample48k: Long,
        val elapsedRealtimeAnchorNanos: Long,
    ) {
        val audibleDurationSamples48k: Long
            get() = (endSample48k - audibleStartSample48k).coerceAtLeast(0)
    }

    private data class Entry(
        val sequence: Long,
        val offset: Int,
        val size: Int,
        val startSample48k: Long,
        val endSample48k: Long,
        val gapReason: GapReason?,
        val segmentId: Long,
    )

    private class Block(val bytes: ByteArray) {
        val entries = ArrayList<Entry>()
        var used = 0
        var next: Block? = null
        val firstSequence: Long get() = entries.first().sequence
        val lastSequence: Long get() = entries.last().sequence
    }

    private class PinState(
        val pin: Pin,
        var nextUnread: Long,
        var block: Block,
        var entryIndex: Int,
        var lastReadNanos: Long,
    )

    private val blockCostBytes: Long =
        roundUp(blockSizeBytes.toLong() + ARRAY_HEADER_ALLOWANCE_BYTES, allocationPageBytes.toLong()) +
            BLOCK_COST_BYTES
    init {
        require(blockSizeBytes > 0 && allocationPageBytes > 0)
        require(encoderDelaySamples48k in 0..65_535 && cutPreRollSamples48k in 0..65_535)
        require(saveReserveBytes >= 0)
        require(pinIdleTimeoutNanos > 0)
        // Two blocks are needed so an unpinned writer can always roll over. The reserve is part
        // of maxBytes, not an extra allocation outside the advertised ceiling.
        require(maxBytes >= 2L * (blockCostBytes + ENTRY_COST_BYTES) + saveReserveBytes)
    }
    private val lock = Any()
    private val blocks = ArrayDeque<Block>()
    private val pins = HashMap<Long, PinState>()
    private var nextPinId = 0L
    private var nextSequence = 0L
    private var generation = 0L
    private var lastExposedSequence = -1L
    private var nextSample48k = 0L
    private var audibleStart48k = encoderDelaySamples48k.toLong()
    private var entryCount = 0L

    val budgetedBytes: Long get() = synchronized(lock) { budgetedBytesLocked() }
    val blockCount: Int get() = synchronized(lock) { blocks.size }
    val oldestAudibleSample48k: Long get() = synchronized(lock) { audibleStart48k }
    val endSample48k: Long get() = synchronized(lock) { nextSample48k }
    val nextPacketSequence: Long get() = synchronized(lock) { nextSequence }
    val sessionGeneration: Long get() = synchronized(lock) { generation }

    /** The caller must run on the codec worker and report every refusal; no silent time shift. */
    fun append(packet: ByteArray, durationSamples48k: Int, segmentId: Long = 0L,
        expectedGeneration: Long? = null, captureEndSample48k: Long? = null): AppendResult = synchronized(lock) {
        require(packet.isNotEmpty() && durationSamples48k in 1..5_760)
        if (expectedGeneration != null && expectedGeneration != generation)
            return@synchronized AppendResult.SESSION_RESET
        if (packet.size > blockSizeBytes) return@synchronized AppendResult.PACKET_TOO_LARGE
        val duration = captureEndSample48k?.let {
            require(it >= nextSample48k)
            it - nextSample48k
        } ?: durationSamples48k.toLong()
        appendLocked(packet, duration, null, segmentId)
    }

    /** Insert missing time before appending later audio. A refused gap must be retried first. */
    fun appendGap(durationSamples48k: Long, reason: GapReason,
        expectedGeneration: Long? = null): AppendResult = synchronized(lock) {
        require(durationSamples48k > 0)
        if (expectedGeneration != null && expectedGeneration != generation)
            return@synchronized AppendResult.SESSION_RESET
        val tail = blocks.peekLast()?.entries?.lastOrNull()
        // A save that already copied this gap must see later time as a new sequence when it
        // catches up. Never extend an item after any pin window has exposed its sequence.
        if (tail?.gapReason == reason && tail.sequence > lastExposedSequence) {
            check(tail.endSample48k <= Long.MAX_VALUE - durationSamples48k)
            val block = blocks.peekLast()!!
            block.entries[block.entries.lastIndex] = tail.copy(endSample48k = tail.endSample48k + durationSamples48k)
            nextSample48k += durationSamples48k
            return@synchronized AppendResult.ADDED
        }
        appendLocked(null, durationSamples48k, reason, 0L)
    }

    /** EOS may leave at most encoder lookahead unreported; keep the index on capture time. */
    fun alignLastPacketEnd(captureEndSample48k: Long, expectedGeneration: Long): AppendResult = synchronized(lock) {
        if (expectedGeneration != generation) return@synchronized AppendResult.SESSION_RESET
        require(captureEndSample48k >= nextSample48k)
        if (captureEndSample48k == nextSample48k) return@synchronized AppendResult.ADDED
        val tail = blocks.peekLast() ?: error("Opus encoder produced no packet")
        val last = tail.entries.lastOrNull() ?: error("Opus encoder produced no packet")
        check(last.gapReason == null) { "Cannot align an Opus gap as a packet" }
        if (last.sequence <= lastExposedSequence) {
            // A save already copied that packet. Its catch-up cursor must see the small EOS
            // shortfall as a separate, explicit silence entry instead of losing the extension.
            return@synchronized appendLocked(null, captureEndSample48k - nextSample48k,
                GapReason.ENCODER_PADDING, 0L)
        }
        tail.entries[tail.entries.lastIndex] = last.copy(endSample48k = captureEndSample48k)
        nextSample48k = captureEndSample48k
        AppendResult.ADDED
    }

    private fun appendLocked(packet: ByteArray?, duration: Long, reason: GapReason?, segmentId: Long): AppendResult {
        check(nextSample48k <= Long.MAX_VALUE - duration)
        val size = packet?.size ?: 0
        val needsBlock = blocks.peekLast()?.let { it.used + size > blockSizeBytes } ?: true
        val additional = ENTRY_COST_BYTES + if (needsBlock) blockCostBytes else 0L
        val hasUnreadSave = pins.values.any { it.nextUnread < it.pin.window.nextSequence }
        val limit = if (hasUnreadSave) maxBytes else maxBytes - saveReserveBytes
        var projected = budgetedBytesLocked() + additional
        var drops = 0
        var pinBlocked = false
        for (block in blocks) {
            if (projected <= limit) break
            if (!needsBlock && block === blocks.peekLast()) break
            if (isPinnedLocked(block) && !evictStalePinBlockingLocked(block)) { pinBlocked = true; break }
            projected -= blockCostBytes + block.entries.size.toLong() * ENTRY_COST_BYTES
            drops++
        }
        if (projected > limit) return if (pinBlocked) AppendResult.SAVE_READER_LAG
            else AppendResult.CAPACITY_EXHAUSTED

        val prepared = if (needsBlock && drops == 0) try {
            val bytes = allocateBlock(blockSizeBytes)
            require(bytes.size == blockSizeBytes)
            Arrays.fill(bytes, 0)
            Block(bytes)
        } catch (_: OutOfMemoryError) {
            val oldest = blocks.peekFirst()
            if (oldest == null || isPinnedLocked(oldest)) return AppendResult.ALLOCATION_FAILED
            drops = 1 // Recycle the oldest block instead of discarding new PCM after an OOM.
            null
        } else null
        var recycled: Block? = null
        repeat(drops) { index ->
            val old = removeOldestBlockLocked()
            if (needsBlock && index == 0) recycled = old
        }
        val tail = if (needsBlock) checkNotNull(recycled ?: prepared).also { new ->
            blocks.peekLast()?.next = new
            blocks.addLast(new)
        } else blocks.peekLast()!!
        packet?.copyInto(tail.bytes, tail.used)
        tail.entries.add(Entry(nextSequence++, tail.used, size, nextSample48k,
            nextSample48k + duration, reason, segmentId))
        tail.used += size
        nextSample48k += duration
        entryCount++
        if (blocks.size == 1 && drops > 0) {
            audibleStart48k = maxOf(audibleStart48k,
                tail.entries.first().startSample48k + cutPreRollSamples48k)
        }
        return AppendResult.ADDED
    }

    /** Explicit pressure cut. The detailed cut result and adjustable ceiling belong to PR 3. */
    fun dropOldestBlock(): Boolean = synchronized(lock) {
        val first = blocks.peekFirst() ?: return@synchronized false
        if (blocks.size <= 1 || (isPinnedLocked(first) && !evictStalePinBlockingLocked(first)))
            return@synchronized false
        removeOldestBlockLocked()
        true
    }

    /** A save may open successive windows from its last copied sequence to catch up with capture. */
    fun pinWindow(fromSequence: Long? = null, expectedGeneration: Long? = null): Pin? = synchronized(lock) {
        if (fromSequence != null) require(expectedGeneration != null) {
            "Catch-up save requires its original Opus session generation"
        }
        check(expectedGeneration == null || expectedGeneration == generation) {
            "Opus packet session reset before save catch-up"
        }
        val first = blocks.peekFirst() ?: return@synchronized null
        val start = fromSequence ?: first.firstSequence
        check(start >= first.firstSequence) { "Opus packet sequence lapped before save" }
        if (start == nextSequence) return@synchronized null
        require(start < nextSequence)
        val block = blocks.first { start in it.firstSequence..it.lastSequence }
        val entryIndex = block.entries.indexOfFirst { it.sequence == start }
        check(entryIndex >= 0)
        val firstEntry = block.entries[entryIndex]
        val id = ++nextPinId
        val window = Window(generation, start, nextSequence, firstEntry.startSample48k,
            maxOf(audibleStart48k, firstEntry.startSample48k), nextSample48k,
            elapsedRealtimeAnchorNanos)
        val pin = Pin(this, id, window)
        pins[id] = PinState(pin, start, block, entryIndex, nanoTime())
        lastExposedSequence = nextSequence - 1
        pin
    }

    /** No implicit outer reference: [close] releases the store even if a caller keeps the pin. */
    class Pin internal constructor(
        @Volatile private var owner: OpusPacketBlockStore?,
        private val id: Long,
        val window: Window,
    ) : AutoCloseable {
        private var invalidationReason: String? = null
        @Volatile private var completed = false

        /** O(1) amortized per entry; the copied entry is released before returning it. */
        fun readNext(): Item? {
            if (completed) return null
            val store = owner ?: error(invalidationReason ?: "Opus packet pin is closed")
            return store.readNext(id)
        }

        internal fun invalidate(reason: String) { invalidationReason = reason; owner = null }
        internal fun complete() { completed = true; owner = null }

        /** Save writers call this while waiting on a slow destination under memory pressure. */
        fun keepAlive() {
            if (completed) return
            val store = owner ?: error(invalidationReason ?: "Opus packet pin is closed")
            store.keepAlivePin(id)
        }

        override fun close() {
            val store = owner ?: return
            owner = null
            store.closePin(id)
        }
    }

    private fun readNext(id: Long): Item? = synchronized(lock) {
        val state = pins[id] ?: error("Opus packet pin is closed")
        if (state.nextUnread >= state.pin.window.nextSequence) return@synchronized null
        val block = state.block
        val entry = block.entries[state.entryIndex]
        check(entry.sequence == state.nextUnread) { "Opus packet cursor gap" }
        val item = if (entry.gapReason == null) Item.Packet(entry.sequence,
            entry.startSample48k, entry.endSample48k,
            block.bytes.copyOfRange(entry.offset, entry.offset + entry.size), entry.segmentId)
        else Item.Gap(entry.sequence, entry.startSample48k, entry.endSample48k,
            entry.gapReason)
        state.nextUnread++
        state.lastReadNanos = nanoTime()
        if (++state.entryIndex == block.entries.size) {
            state.block = block.next ?: block
            state.entryIndex = if (block.next == null) block.entries.size else 0
        }
        if (state.nextUnread >= state.pin.window.nextSequence) {
            pins.remove(id)
            state.pin.complete()
        }
        item
    }

    private fun closePin(id: Long) { synchronized(lock) { pins.remove(id) } }
    private fun keepAlivePin(id: Long) { synchronized(lock) {
        val state = pins[id] ?: error("Opus packet pin is closed or reclaimed")
        state.lastReadNanos = nanoTime()
    } }

    /** Stop/session reset: zero all audio, invalidate readers, and release all blocks. */
    fun clear(newElapsedRealtimeAnchorNanos: Long = nanoTime()) = synchronized(lock) {
        clearLocked(newElapsedRealtimeAnchorNanos)
    }

    /** An old worker may erase only the session it created. */
    fun clearIfGeneration(
        expectedGeneration: Long,
        newElapsedRealtimeAnchorNanos: Long = nanoTime(),
    ): Boolean = synchronized(lock) {
        if (generation != expectedGeneration) return@synchronized false
        clearLocked(newElapsedRealtimeAnchorNanos)
        true
    }

    private fun clearLocked(newElapsedRealtimeAnchorNanos: Long) {
        pins.values.forEach { it.pin.invalidate("Opus packet pin invalidated by clear") }
        pins.clear()
        while (blocks.isNotEmpty()) zeroAndDetach(blocks.removeFirst())
        generation++
        nextSample48k = 0
        audibleStart48k = encoderDelaySamples48k.toLong()
        entryCount = 0
        elapsedRealtimeAnchorNanos = newElapsedRealtimeAnchorNanos
    }

    private fun isPinnedLocked(block: Block): Boolean = pins.values.any { state ->
            state.nextUnread <= block.lastSequence && state.pin.window.nextSequence > block.firstSequence
        }

    private fun evictStalePinBlockingLocked(block: Block): Boolean {
        val now = nanoTime()
        val iterator = pins.values.iterator()
        while (iterator.hasNext()) {
            val state = iterator.next()
            if (state.nextUnread <= block.lastSequence &&
                state.pin.window.nextSequence > block.firstSequence &&
                now - state.lastReadNanos >= pinIdleTimeoutNanos) {
                state.pin.invalidate("Opus packet pin reclaimed to keep capture running")
                iterator.remove()
            }
        }
        return !isPinnedLocked(block)
    }

    private fun removeOldestBlockLocked(): Block {
        val old = blocks.removeFirst()
        entryCount -= old.entries.size
        blocks.peekFirst()?.let { next ->
            audibleStart48k = maxOf(audibleStart48k,
                next.entries.first().startSample48k + cutPreRollSamples48k)
        }
        zeroAndDetach(old)
        return old
    }

    private fun zeroAndDetach(block: Block) {
        Arrays.fill(block.bytes, 0)
        block.entries.clear()
        block.next = null
        block.used = 0
    }

    private fun budgetedBytesLocked(): Long =
        blocks.size.toLong() * blockCostBytes + entryCount * ENTRY_COST_BYTES

    companion object {
        // 64 bytes of array-header slack keep the payload and header within a 16 KiB page.
        const val DEFAULT_BLOCK_BYTES = 16 * 1024 - 64
        const val DEFAULT_MAX_BYTES = 32L * 1024 * 1024
        const val DEFAULT_SAVE_RESERVE_BYTES = 512L * 1024
        private const val DEFAULT_PAGE_BYTES = 16 * 1024
        private const val ARRAY_HEADER_ALLOWANCE_BYTES = 64L
        private const val BLOCK_COST_BYTES = 64L
        private const val ENTRY_COST_BYTES = 56L
        const val DEFAULT_PIN_IDLE_TIMEOUT_NANOS = 30L * 1_000_000_000L

        private fun roundUp(value: Long, step: Long): Long =
            ((value + step - 1) / step) * step
    }
}
