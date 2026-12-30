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
) {
    init {
        require(blockSize > 0 && maxBlocks > 0 && initialBlocks in 1..maxBlocks)
    }

    private class Block(val bytes: ByteArray, var start: Long = 0L, var used: Int = 0)
    private val active = ArrayDeque<Block>(maxBlocks + 1)
    private val spare = ArrayDeque<Block>(maxBlocks + 1)
    private val blockLimit = maxBlocks
    private var allocatedBlocks = initialBlocks
    private var nextCursor = 0L
    private var firstCursor = 0L

    init { repeat(initialBlocks) { spare.addLast(Block(ByteArray(blockSize))) } }

    val writeCursor: Long get() = nextCursor
    val oldestCursor: Long get() = firstCursor
    val allocatedBytes: Int get() = allocatedBlocks * blockSize
    val activeBlockCount: Int get() = active.size

    /** Allocate on a management thread, never on the capture thread. */
    fun reserveBlock(): Boolean {
        return resizeBlocks(allocatedBlocks + 1)
    }

    /** Management-thread resize. Growth either installs all new blocks or installs none. */
    fun resizeBlocks(target: Int): Boolean {
        if (target !in 1..blockLimit) return false
        if (target > allocatedBlocks) {
            val additions: ArrayList<Block>
            try {
                additions = ArrayList(target - allocatedBlocks)
                repeat(target - allocatedBlocks) { additions.add(Block(ByteArray(blockSize))) }
            } catch (_: OutOfMemoryError) {
                return false
            }
            for (block in additions) spare.addLast(block)
        } else {
            while (allocatedBlocks > target) {
                if (spare.isNotEmpty()) spare.removeLast()
                else {
                    val removed = active.removeFirst()
                    firstCursor = removed.start + removed.used
                }
                allocatedBlocks--
            }
        }
        allocatedBlocks = target
        return true
    }

    /** Remove a whole oldest block in O(1). The remaining payload is not copied. */
    fun dropOldestBlock(): Int {
        if (active.size == 1 && spare.isEmpty()) return 0
        val block = active.pollFirst() ?: return 0
        firstCursor = block.start + block.used
        allocatedBlocks--
        return block.used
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
