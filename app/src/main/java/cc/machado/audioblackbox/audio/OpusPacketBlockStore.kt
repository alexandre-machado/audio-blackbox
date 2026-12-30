package cc.machado.audioblackbox.audio

import java.util.ArrayDeque

/**
 * Packet-aligned, bounded memory for an eventual Opus encoder worker. This class is not wired to
 * capture yet. It never splits or re-encodes a packet; a pin keeps the exact window readable while
 * newer packets arrive. All methods use one lock so a reader cannot observe a half-written packet.
 *
 * [maxBytes] includes fixed-size block arrays and a conservative allowance for block and packet
 * descriptors. The actual heap/RSS cost must still be measured on a device before enabling this.
 */
internal class OpusPacketBlockStore(
    private val blockSizeBytes: Int = DEFAULT_BLOCK_BYTES,
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
    private val preRollSamples48k: Int,
) {
    init {
        require(blockSizeBytes > 0)
        require(maxBytes >= blockSizeBytes + BLOCK_OVERHEAD_BYTES + PACKET_OVERHEAD_BYTES)
        require(preRollSamples48k in 0..65_535)
    }

    data class Packet(
        val sequence: Long,
        val startSample48k: Long,
        val endSample48k: Long,
        val bytes: ByteArray,
    )

    data class Window(
        val firstSequence: Long,
        val nextSequence: Long,
        val decodeStartSample48k: Long,
        val audibleStartSample48k: Long,
        val endSample48k: Long,
    )

    enum class AppendResult { ADDED, PINNED_CAPACITY, PACKET_TOO_LARGE }

    private data class Entry(
        val sequence: Long,
        val offset: Int,
        val size: Int,
        val startSample48k: Long,
        val endSample48k: Long,
    )

    private class Block(val bytes: ByteArray) {
        val entries = ArrayList<Entry>()
        var used = 0
        val firstSequence: Long get() = entries.first().sequence
        val lastSequence: Long get() = entries.last().sequence
    }

    private val lock = Any()
    private val blocks = ArrayDeque<Block>()
    private val pins = HashMap<Long, LongRange>()
    private var nextPinId = 0L
    private var nextSequence = 0L
    private var nextSample48k = 0L
    private var audibleStart48k = preRollSamples48k.toLong()
    private var packetCount = 0

    val budgetedBytes: Int get() = synchronized(lock) { budgetedBytesLocked() }
    val blockCount: Int get() = synchronized(lock) { blocks.size }
    val oldestAudibleSample48k: Long get() = synchronized(lock) { audibleStart48k }
    val endSample48k: Long get() = synchronized(lock) { nextSample48k }

    /** The caller runs on the codec worker, never on the AudioRecord capture thread. */
    fun append(packet: ByteArray, durationSamples48k: Int): AppendResult = synchronized(lock) {
        require(durationSamples48k in 1..5_760)
        require(packet.isNotEmpty())
        if (packet.size > blockSizeBytes) return@synchronized AppendResult.PACKET_TOO_LARGE
        check(nextSample48k <= Long.MAX_VALUE - durationSamples48k)

        val needsBlock = blocks.peekLast()?.let { it.used + packet.size > blockSizeBytes } ?: true
        val additional = PACKET_OVERHEAD_BYTES +
            if (needsBlock) blockSizeBytes + BLOCK_OVERHEAD_BYTES else 0
        var projected = budgetedBytesLocked() + additional
        var drops = 0
        for (block in blocks) {
            if (projected <= maxBytes) break
            // The current tail cannot be dropped when the new packet is going into it.
            if ((!needsBlock && block === blocks.peekLast()) || isPinned(block)) break
            projected -= blockSizeBytes + BLOCK_OVERHEAD_BYTES + block.entries.size * PACKET_OVERHEAD_BYTES
            drops++
        }
        if (projected > maxBytes) return@synchronized AppendResult.PINNED_CAPACITY

        repeat(drops) { removeOldestBlockLocked() }
        val tail = if (needsBlock) Block(ByteArray(blockSizeBytes)).also { blocks.addLast(it) }
            else blocks.peekLast()!!
        packet.copyInto(tail.bytes, tail.used)
        tail.entries.add(Entry(nextSequence++, tail.used, packet.size, nextSample48k,
            nextSample48k + durationSamples48k))
        tail.used += packet.size
        nextSample48k += durationSamples48k
        packetCount++
        if (blocks.size == 1) {
            audibleStart48k = maxOf(audibleStart48k,
                tail.entries.first().startSample48k + preRollSamples48k)
        }
        AppendResult.ADDED
    }

    /** Drop a complete oldest block for memory pressure. Never discard a pinned or sole block. */
    fun dropOldestBlock(): Boolean = synchronized(lock) {
        val first = blocks.peekFirst() ?: return@synchronized false
        if (blocks.size <= 1 || isPinned(first)) return@synchronized false
        removeOldestBlockLocked()
        true
    }

    /** Pin a stable packet interval; subsequent appends may fail rather than overwrite it. */
    fun pinWindow(): Pin? = synchronized(lock) {
        val first = blocks.peekFirst() ?: return@synchronized null
        val id = ++nextPinId
        val range = first.firstSequence..(nextSequence - 1)
        pins[id] = range
        Pin(id, Window(first.firstSequence, nextSequence, first.entries.first().startSample48k,
            audibleStart48k, nextSample48k))
    }

    inner class Pin internal constructor(private val id: Long, val window: Window) : AutoCloseable {
        fun packet(sequence: Long): Packet = synchronized(lock) {
            check(pins.containsKey(id)) { "Opus packet window is closed" }
            require(sequence >= window.firstSequence && sequence < window.nextSequence)
            for (block in blocks) {
                if (sequence < block.firstSequence || sequence > block.lastSequence) continue
                val entry = block.entries.first { it.sequence == sequence }
                return@synchronized Packet(entry.sequence, entry.startSample48k, entry.endSample48k,
                    block.bytes.copyOfRange(entry.offset, entry.offset + entry.size))
            }
            error("Pinned Opus packet $sequence was discarded")
        }

        override fun close() { synchronized(lock) { pins.remove(id) } }
    }

    private fun isPinned(block: Block): Boolean = pins.values.any { range ->
        range.first <= block.lastSequence && range.last >= block.firstSequence
    }

    private fun removeOldestBlockLocked() {
        val old = blocks.removeFirst()
        packetCount -= old.entries.size
        blocks.peekFirst()?.let { next ->
            audibleStart48k = maxOf(audibleStart48k,
                next.entries.first().startSample48k + preRollSamples48k)
        }
    }

    private fun budgetedBytesLocked(): Int =
        blocks.size * (blockSizeBytes + BLOCK_OVERHEAD_BYTES) + packetCount * PACKET_OVERHEAD_BYTES

    companion object {
        const val DEFAULT_BLOCK_BYTES = 16 * 1024
        const val DEFAULT_MAX_BYTES = 32 * 1024 * 1024
        // Conservative accounting, not a claim about JVM object layout.
        private const val BLOCK_OVERHEAD_BYTES = 64
        private const val PACKET_OVERHEAD_BYTES = 48
    }
}
