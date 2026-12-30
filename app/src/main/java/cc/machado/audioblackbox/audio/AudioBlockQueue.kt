package cc.machado.audioblackbox.audio

import java.util.ArrayDeque

/**
 * Preallocated, single-writer block store for the optional automatic retention mode.
 * The caller owns synchronization. Blocks are reserved off the capture thread; [append]
 * only copies into existing arrays or recycles an expired head block.
 */
internal class AudioBlockQueue(
    private val blockSize: Int,
    maxBlocks: Int,
    initialBlocks: Int,
    private val allocateBlock: (Int) -> ByteArray = { ByteArray(it) },
) {
    init {
        require(blockSize > 0 && maxBlocks > 0 && initialBlocks in 1..maxBlocks)
    }

    internal class Block(val bytes: ByteArray, var start: Long = 0L, var used: Int = 0)
    private val active = ArrayDeque<Block>(maxBlocks + 1)
    private val spare = ArrayDeque<Block>(maxBlocks + 1)
    private val blockLimit = maxBlocks
    private var allocatedBlocks = initialBlocks
    private var nextCursor = 0L
    private var firstCursor = 0L

    init { repeat(initialBlocks) { spare.addLast(Block(allocateBlock(blockSize))) } }

    val writeCursor: Long get() = nextCursor
    val oldestCursor: Long get() = firstCursor
    val allocatedBytes: Int get() = allocatedBlocks * blockSize
    val activeBlockCount: Int get() = active.size
    val allocatedBlockCount: Int get() = allocatedBlocks

    /** A prepared allocation is never created while the RingBuffer capture lock is held. */
    fun prepareBlocks(count: Int): List<Block>? = try {
        require(count >= 0)
        ArrayList<Block>(count).also { prepared ->
            repeat(count) { prepared.add(Block(allocateBlock(blockSize))) }
        }
    } catch (_: OutOfMemoryError) {
        null
    }

    fun attachPrepared(blocks: List<Block>) {
        require(allocatedBlocks + blocks.size <= blockLimit)
        for (block in blocks) spare.addLast(block)
        allocatedBlocks += blocks.size
    }

    /** Allocate on a management thread, never on the capture thread. */
    fun reserveBlock(): Boolean {
        return resizeBlocks(allocatedBlocks + 1)
    }

    /** Management-thread resize. Growth either installs all new blocks or installs none. */
    fun resizeBlocks(target: Int): Boolean {
        if (target !in 1..blockLimit) return false
        if (target > allocatedBlocks) {
            attachPrepared(prepareBlocks(target - allocatedBlocks) ?: return false)
        } else {
            while (allocatedBlocks > target) {
                if (spare.isNotEmpty()) spare.removeLast()
                else {
                    if (active.size <= 1) return false
                    val removed = active.removeFirst()
                    firstCursor = removed.start + removed.used
                }
                allocatedBlocks--
            }
        }
        allocatedBlocks = target
        return true
    }

    /** Release an empty block first; never drop the only active writer block. */
    fun dropOldestBlock(): BlockDropResult {
        if (allocatedBlocks <= 1) return BlockDropResult.NONE
        if (spare.isNotEmpty()) {
            spare.removeLast()
            allocatedBlocks--
            return BlockDropResult(freedBytes = blockSize, lostAudioBytes = 0)
        }
        if (active.size <= 1) return BlockDropResult.NONE
        val block = active.removeFirst()
        firstCursor = block.start + block.used
        allocatedBlocks--
        return BlockDropResult(freedBytes = blockSize, lostAudioBytes = block.used)
    }

    fun append(source: ByteArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= source.size)
        var sourceOffset = offset
        var remaining = length
        while (remaining > 0) {
            var tail = active.peekLast()
            if (tail == null || tail.used == blockSize) {
                tail = spare.pollFirst() ?: active.pollFirst()!!.also {
                    firstCursor = it.start + it.used
                }
                tail.start = nextCursor
                tail.used = 0
                active.addLast(tail)
            }
            val count = minOf(remaining, blockSize - tail.used)
            System.arraycopy(source, sourceOffset, tail.bytes, tail.used, count)
            tail.used += count
            sourceOffset += count
            remaining -= count
            nextCursor += count
        }
    }

    fun read(cursor: Long, destination: ByteArray, destinationOffset: Int, length: Int) {
        require(cursor >= firstCursor && cursor + length <= nextCursor)
        require(destinationOffset >= 0 && length >= 0 && destinationOffset + length <= destination.size)
        var position = cursor
        var out = destinationOffset
        var remaining = length
        for (block in active) {
            if (remaining == 0) break
            val end = block.start + block.used
            if (position >= end) continue
            check(position >= block.start) { "block queue has a cursor gap" }
            val inside = (position - block.start).toInt()
            val count = minOf(remaining, block.used - inside)
            System.arraycopy(block.bytes, inside, destination, out, count)
            position += count
            out += count
            remaining -= count
        }
        check(remaining == 0) { "block queue ended before requested cursor" }
    }

    fun clear() {
        while (active.isNotEmpty()) {
            val block = active.removeFirst()
            java.util.Arrays.fill(block.bytes, 0)
            block.start = 0
            block.used = 0
            spare.addLast(block)
        }
        firstCursor = 0
        nextCursor = 0
    }
}

data class BlockDropResult(val freedBytes: Int, val lostAudioBytes: Int) {
    companion object { val NONE = BlockDropResult(0, 0) }
}
