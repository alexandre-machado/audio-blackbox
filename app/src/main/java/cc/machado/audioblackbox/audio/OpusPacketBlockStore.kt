package cc.machado.audioblackbox.audio

import android.os.SystemClock
import java.util.ArrayDeque
import java.util.Arrays
import java.util.concurrent.TimeUnit

/**
 * Bounded packet index for the future off-capture-thread Opus worker; no capture wiring yet.
 * Page-rounded arrays and descriptor allowances count against [maxBytes]. Device RSS validation
 * remains necessary before the worker is enabled.
 */
internal class OpusPacketBlockStore(
    private val blockSizeBytes: Int = DEFAULT_BLOCK_BYTES,
    private var maxBytes: Long = DEFAULT_MAX_BYTES,
    private val allowCeilingGrowth: Boolean = false,
    initialRetentionSamples48k: Long? = null,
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
    enum class CutReason { CAPACITY, MEMORY_PRESSURE, CONFIGURATION, EXPLICIT, ALLOCATION_FAILURE }
    data class CutReport(
        val reason: CutReason,
        val bytesFreed: Long,
        val durationLostSamples48k: Long,
        val blocksRemoved: Int,
    )
    data class CeilingAdjustment(
        val effectiveBytes: Long,
        val cut: CutReport?,
        val growthDeferred: Boolean,
        val blockedByReader: Boolean,
    )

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
        /** Cumulative packet audio; gaps advance wall time but do not spend manual retention. */
        val audioEndSamples48k: Long,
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
    private val minimumCeilingBytes = 2L * (blockCostBytes + ENTRY_COST_BYTES) + saveReserveBytes
    init {
        require(blockSizeBytes > 0 && allocationPageBytes > 0)
        require(encoderDelaySamples48k in 0..65_535 && cutPreRollSamples48k in 0..65_535)
        require(saveReserveBytes >= 0)
        require(initialRetentionSamples48k == null || initialRetentionSamples48k > 0)
        require(pinIdleTimeoutNanos > 0)
        // Two blocks are needed so an unpinned writer can always roll over. The reserve is part
        // of maxBytes, not an extra allocation outside the advertised ceiling.
        require(maxBytes >= minimumCeilingBytes)
    }
    private val lock = java.lang.Object()
    private val blocks = ArrayDeque<Block>()
    private val pins = HashMap<Long, PinState>()
    private var nextPinId = 0L
    private var nextSequence = 0L
    private var generation = 0L
    private var workerClaimed = false
    private var lastExposedSequence = -1L
    private var nextSample48k = 0L
    private var packetAudioSamples48k = 0L
    private var audibleStart48k = encoderDelaySamples48k.toLong()
    private var entryCount = 0L
    private var effectiveCeilingBytes = maxBytes
    private var retentionSamples48k: Long? = initialRetentionSamples48k
    private var pressureHoldUntilNanos = Long.MIN_VALUE
    private var latestCut: CutReport? = null
    private var pendingPressureCut = false
    private var cutDurationTotal48k = 0L
    private var cutBytesFreedTotal = 0L
    private var changeVersion = 0L

    val budgetedBytes: Long get() = synchronized(lock) { budgetedBytesLocked() }
    val blockCount: Int get() = synchronized(lock) { blocks.size }
    val oldestAudibleSample48k: Long get() = synchronized(lock) { audibleStart48k }
    val endSample48k: Long get() = synchronized(lock) { nextSample48k }
    /** Timeline floor of the last configured duration of actual packet audio. */
    val retentionFloorSample48k: Long get() = synchronized(lock) { retentionFloorLocked() }
    val nextPacketSequence: Long get() = synchronized(lock) { nextSequence }
    val sessionGeneration: Long get() = synchronized(lock) { generation }
    val ceilingBytes: Long get() = synchronized(lock) { effectiveCeilingBytes }
    val lastCut: CutReport? get() = synchronized(lock) { latestCut }
    /** Monotonic totals let retention account for every cut, even if only the latest reason is read. */
    val totalCutDurationSamples48k: Long get() = synchronized(lock) { cutDurationTotal48k }
    val totalCutBytesFreed: Long get() = synchronized(lock) { cutBytesFreedTotal }

    /** A codec worker owns this memory for its whole lifetime, including after a reset. */
    fun claimWorker() = synchronized(lock) {
        check(!workerClaimed) { "Opus packet store already belongs to a worker" }
        workerClaimed = true
    }

    /** Shrink immediately; growth after a pressure cut waits for the monotonic hold period. */
    fun adjustCeiling(requestedBytes: Long, underPressure: Boolean = false): CeilingAdjustment = synchronized(lock) {
        if (allowCeilingGrowth && requestedBytes > maxBytes) maxBytes = requestedBytes
        val target = requestedBytes.coerceIn(minimumCeilingBytes, maxBytes)
        val now = nanoTime()
        if (target > effectiveCeilingBytes && now < pressureHoldUntilNanos)
            return@synchronized CeilingAdjustment(effectiveCeilingBytes, null, true, false)
        if (underPressure && target < effectiveCeilingBytes)
            pressureHoldUntilNanos = if (now > Long.MAX_VALUE - PRESSURE_HOLD_NANOS)
                Long.MAX_VALUE else now + PRESSURE_HOLD_NANOS
        if (underPressure && target < effectiveCeilingBytes) pendingPressureCut = true
        else if (!underPressure && target > effectiveCeilingBytes) pendingPressureCut = false
        effectiveCeilingBytes = target
        val beforeBytes = budgetedBytesLocked()
        val beforeStart = audibleStart48k.coerceAtMost(nextSample48k)
        var removed = 0
        var blocked = false
        val hasUnreadSave = pins.values.any { it.nextUnread < it.pin.window.nextSequence }
        val limit = if (hasUnreadSave) target else target - saveReserveBytes
        while (budgetedBytesLocked() > limit && blocks.size > 1) {
            val oldest = blocks.peekFirst() ?: break
            if (isPinnedLocked(oldest) && !evictStalePinBlockingLocked(oldest)) {
                blocked = true
                break
            }
            removeOldestBlockLocked()
            removed++
        }
        val cut = if (removed > 0) recordCutLocked(
            if (underPressure || pendingPressureCut) CutReason.MEMORY_PRESSURE
            else CutReason.CONFIGURATION,
            beforeBytes, beforeStart, removed) else null
        CeilingAdjustment(effectiveCeilingBytes, cut, false, blocked)
    }

    /** Manual retention advances the audible floor and erases complete unpinned old blocks. */
    fun setRetentionSamples(samples48k: Long) = synchronized(lock) {
        require(samples48k > 0)
        retentionSamples48k = samples48k
        applyDurationFloorLocked()
    }

    /** Wait for a catch-up item without polling; a reset invalidates the old cursor. */
    fun awaitSequence(expectedGeneration: Long, fromSequence: Long, timeoutMillis: Long): Boolean =
        synchronized(lock) {
            require(timeoutMillis >= 0)
            val timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            val start = System.nanoTime()
            val observedVersion = changeVersion
            while (true) {
                check(generation == expectedGeneration) { "Opus packet session reset before save catch-up" }
                if (nextSequence > fromSequence) return@synchronized true
                if (changeVersion != observedVersion) return@synchronized false
                val remaining = timeoutNanos - (System.nanoTime() - start)
                if (remaining <= 0) return@synchronized false
                TimeUnit.NANOSECONDS.timedWait(lock, remaining)
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }

    /** EOS can complete without another packet; wake a saver waiting for that state change. */
    fun wakeReaders() = synchronized(lock) { changeVersion++; lock.notifyAll() }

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
            applyDurationFloorLocked()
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
        val extension = captureEndSample48k - nextSample48k
        tail.entries[tail.entries.lastIndex] = last.copy(endSample48k = captureEndSample48k,
            audioEndSamples48k = last.audioEndSamples48k + extension)
        packetAudioSamples48k += extension
        nextSample48k = captureEndSample48k
        applyDurationFloorLocked()
        AppendResult.ADDED
    }

    private fun appendLocked(packet: ByteArray?, duration: Long, reason: GapReason?, segmentId: Long): AppendResult {
        check(nextSample48k <= Long.MAX_VALUE - duration)
        val size = packet?.size ?: 0
        val needsBlock = blocks.peekLast()?.let { it.used + size > blockSizeBytes } ?: true
        val additional = ENTRY_COST_BYTES + if (needsBlock) blockCostBytes else 0L
        val hasUnreadSave = pins.values.any { it.nextUnread < it.pin.window.nextSequence }
        val limit = if (hasUnreadSave) effectiveCeilingBytes else effectiveCeilingBytes - saveReserveBytes
        val beforeBytes = budgetedBytesLocked()
        val beforeStart = audibleStart48k.coerceAtMost(nextSample48k)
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
        val audioEnd = packetAudioSamples48k + if (packet == null) 0L else duration
        tail.entries.add(Entry(nextSequence++, tail.used, size, nextSample48k,
            nextSample48k + duration, reason, segmentId, audioEnd))
        packetAudioSamples48k = audioEnd
        tail.used += size
        nextSample48k += duration
        entryCount++
        changeVersion++
        lock.notifyAll()
        if (blocks.size == 1 && drops > 0) {
            audibleStart48k = maxOf(audibleStart48k,
                tail.entries.first().startSample48k + cutPreRollSamples48k)
        }
        if (drops > 0) recordCutLocked(if (pendingPressureCut) CutReason.MEMORY_PRESSURE
            else if (prepared == null && recycled != null && beforeBytes + additional <= limit)
                CutReason.ALLOCATION_FAILURE else CutReason.CAPACITY,
            beforeBytes, beforeStart, drops)
        applyDurationFloorLocked()
        return AppendResult.ADDED
    }

    private fun applyDurationFloorLocked() {
        if (retentionSamples48k == null) return
        val floor = retentionFloorLocked()
        if (floor <= audibleStart48k) return
        val beforeBytes = budgetedBytesLocked()
        val beforeStart = audibleStart48k
        audibleStart48k = floor
        var removed = 0
        while (blocks.size > 1) {
            val oldest = blocks.peekFirst() ?: break
            val lastEnd = oldest.entries.lastOrNull()?.endSample48k ?: break
            if (lastEnd > floor - cutPreRollSamples48k) break
            if (isPinnedLocked(oldest) && !evictStalePinBlockingLocked(oldest)) break
            removeOldestBlockLocked()
            removed++
        }
        if (removed > 0) recordCutLocked(CutReason.CONFIGURATION, beforeBytes, beforeStart,
            removed)
    }

    /** Find the cutoff by cumulative packet audio, then translate it back to the file timeline.
     * Blocks are few; entries within the crossing block are binary searched. A long gap alone
     * never advances this floor, while later audio eventually does. */
    private fun retentionFloorLocked(): Long {
        val retention = retentionSamples48k ?: return 0L
        val target = (packetAudioSamples48k - retention).coerceAtLeast(0L)
        if (target == 0L) return 0L
        for (block in blocks) {
            val entries = block.entries
            if (entries.isEmpty() || entries.last().audioEndSamples48k <= target) continue
            var low = 0
            var high = entries.lastIndex
            while (low < high) {
                val mid = (low + high) ushr 1
                if (entries[mid].audioEndSamples48k <= target) low = mid + 1 else high = mid
            }
            val entry = entries[low]
            val duration = if (entry.gapReason == null)
                entry.endSample48k - entry.startSample48k else 0L
            return entry.startSample48k +
                (target - (entry.audioEndSamples48k - duration)).coerceIn(0L, duration)
        }
        return nextSample48k
    }

    /** Explicit pressure cut. The detailed cut result and adjustable ceiling belong to PR 3. */
    fun dropOldestBlock(): Boolean = synchronized(lock) {
        val first = blocks.peekFirst() ?: return@synchronized false
        if (blocks.size <= 1 || (isPinnedLocked(first) && !evictStalePinBlockingLocked(first)))
            return@synchronized false
        val beforeBytes = budgetedBytesLocked()
        val beforeStart = audibleStart48k.coerceAtMost(nextSample48k)
        removeOldestBlockLocked()
        recordCutLocked(CutReason.EXPLICIT, beforeBytes, beforeStart, 1)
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
        changeVersion++
        lock.notifyAll()
        nextSample48k = 0
        packetAudioSamples48k = 0L
        audibleStart48k = encoderDelaySamples48k.toLong()
        entryCount = 0
        latestCut = null
        pendingPressureCut = false
        cutDurationTotal48k = 0L
        cutBytesFreedTotal = 0L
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

    private fun recordCutLocked(reason: CutReason, beforeBytes: Long, beforeStart: Long,
        removed: Int): CutReport = CutReport(reason,
        (beforeBytes - budgetedBytesLocked()).coerceAtLeast(0),
        (audibleStart48k.coerceAtMost(nextSample48k) - beforeStart).coerceAtLeast(0),
        removed).also {
        latestCut = it
        cutDurationTotal48k += it.durationLostSamples48k
        cutBytesFreedTotal += it.bytesFreed
        if (reason == CutReason.MEMORY_PRESSURE) pendingPressureCut = false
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
        /** Budget the same block and entry charges used by [appendLocked]. */
        internal fun nominalPacketBudget(packetCount: Long, packetBytes: Int): Long {
            require(packetCount >= 0 && packetBytes in 1..DEFAULT_BLOCK_BYTES)
            val packetsPerBlock = DEFAULT_BLOCK_BYTES / packetBytes
            val blocks = (packetCount + packetsPerBlock - 1) / packetsPerBlock
            val blockCost = roundUp(DEFAULT_BLOCK_BYTES.toLong() + ARRAY_HEADER_ALLOWANCE_BYTES,
                DEFAULT_PAGE_BYTES.toLong()) + BLOCK_COST_BYTES
            // One old and one new block can overlap while the duration floor rolls forward.
            return (blocks + 2L) * blockCost + packetCount * ENTRY_COST_BYTES
        }
        const val DEFAULT_PIN_IDLE_TIMEOUT_NANOS = 30L * 1_000_000_000L
        const val PRESSURE_HOLD_NANOS = 60L * 1_000_000_000L

        private fun roundUp(value: Long, step: Long): Long =
            ((value + step - 1) / step) * step
    }
}
