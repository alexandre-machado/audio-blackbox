package cc.machado.audioblackbox.export

import android.net.Uri
import cc.machado.audioblackbox.audio.OpusMemoryWorker
import cc.machado.audioblackbox.audio.OpusPacketBlockStore
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import org.junit.Assert.*
import org.junit.Test

class OpusMemorySaveTest {
    private val packet = byteArrayOf(0xf8.toByte(), 0x11, 0x22)

    private fun store() = OpusPacketBlockStore(blockSizeBytes = 128, maxBytes = 4096,
        saveReserveBytes = 0, allocationPageBytes = 1, nanoTime = System::nanoTime)

    private fun segment(id: Long, first: Long = 0, end: Long = 648) =
        OpusMemoryWorker.Segment(id, first, 312, 1, 0, end)

    private class FakeSink(private val failOnWrite: Boolean = false) : StreamingExportSink {
        val bytes = ByteArrayOutputStream()
        var deleted = false
        var finished = false
        var prepared = false
        override fun openStreaming(displayName: String, mimeType: String): StreamingExportTarget {
            assertEquals("audio/ogg", mimeType)
            return object : StreamingExportTarget {
                override val uri: Uri get() = error("URI is not needed by the save worker")
                override val fileDescriptor = FileDescriptor()
                override val outputStream: OutputStream = if (failOnWrite) object : OutputStream() {
                    override fun write(value: Int) { throw IOException("disk full") }
                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        throw IOException("disk full")
                    }
                } else bytes
                override fun prepare() { prepared = true }
                override fun finish() { finished = true }
                override fun refinalizeMetadata() = Unit
                override fun abortAndDelete() { deleted = true }
                override fun close() = Unit
            }
        }
    }

    /** Oracle: the save copies the exact packet bytes in one serial and uses TOC duration. */
    @Test fun copiesPacketsIntoOneOggStreamWithoutRecoding() {
        val store = store()
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(packet, 960, segmentId = 1, captureEndSample48k = 648))
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(packet, 960, segmentId = 1, captureEndSample48k = 1608))
        val sink = FakeSink()
        val result = OpusMemorySave(store, { listOf(segment(1, end = 1608)) }, sink)
            .save("blackbox_memory.ogg") { it }

        assertEquals(OpusMemorySave.Result.Saved(2, 1608), result)
        assertTrue(sink.prepared && sink.finished)
        assertFalse(sink.deleted)
        val parsed = OggTestParser.parse(sink.bytes.toByteArray())
        assertEquals(4, parsed.packets.size)
        parsed.packets.drop(2).forEach { assertArrayEquals(packet, it) }
        assertEquals(1, parsed.pages.map { it.serial }.distinct().size)
        assertEquals(4, parsed.pages.last().flags)
        assertEquals(1920L, parsed.pages.last().granule)
    }

    @Test fun liveSaveRechecksStopWhileWaitingForMorePackets() {
        val store = store()
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
        val sink = FakeSink()
        var checks = 0
        val result = OpusMemorySave(store, { listOf(segment(1)) }, sink,
            catchUpTimeoutNanos = java.util.concurrent.TimeUnit.SECONDS.toNanos(1))
            .save("blackbox_live.ogg", followUntilStopped = true) { end ->
            if (++checks >= 2) end else null
        }
        assertEquals(OpusMemorySave.Result.Saved(1, 648), result)
        assertTrue(checks >= 2)
        assertTrue(sink.finished)
    }

    /** Oracle: after a successful save, the next file begins at the new export floor. */
    @Test fun savedFloorExcludesEarlierPacketsFromNextFile() {
        val store = store()
        repeat(8) { index ->
            store.append(packet, 960, segmentId = 1,
                captureEndSample48k = (index + 1) * 960L)
        }
        val sink = FakeSink()
        var savedAt = -1L
        val result = OpusMemorySave(store, { listOf(segment(1, end = 7680)) }, sink)
            .save("blackbox_after_previous_save.ogg", minimumAudibleSample48k = 5760,
                onSavedAt = { savedAt = it }) { it }
        assertEquals(OpusMemorySave.Result.Saved(6, 1920), result)
        assertEquals(7680L, savedAt)
        val parsed = OggTestParser.parse(sink.bytes.toByteArray())
        assertEquals(8, parsed.packets.size)
        assertArrayEquals(packet, parsed.packets.last())
    }

    /** Oracle: the store's audible start already includes encoder delay, so header skip is 312. */
    @Test fun initialEncoderDelayIsNotCountedTwice() {
        val store = OpusPacketBlockStore(blockSizeBytes = 128, maxBytes = 4096,
            encoderDelaySamples48k = 312, saveReserveBytes = 0,
            allocationPageBytes = 1, nanoTime = System::nanoTime)
        store.append(packet, 960, segmentId = 1)
        store.append(packet, 960, segmentId = 1)
        val sink = FakeSink()
        assertEquals(OpusMemorySave.Result.Saved(2, 1608),
            OpusMemorySave(store, { listOf(segment(1, end = 1920)) }, sink)
                .save("blackbox_delay.ogg") { it })
        val parsed = OggTestParser.parse(sink.bytes.toByteArray())
        val head = parsed.packets.first()
        assertEquals(312, (head[10].toInt() and 255) or ((head[11].toInt() and 255) shl 8))
        assertEquals(1920L, parsed.pages.last().granule)
    }

    /** Oracle: a cut discards encoder priming, so only retained pre-roll is skipped. */
    @Test fun cutStartUsesRetainedPreRollInsteadOfOriginalEncoderDelay() {
        val store = OpusPacketBlockStore(blockSizeBytes = packet.size, maxBytes = 4096,
            encoderDelaySamples48k = 312, cutPreRollSamples48k = 3840,
            saveReserveBytes = 0, allocationPageBytes = 1, nanoTime = System::nanoTime)
        repeat(6) { store.append(packet, 960, segmentId = 1) }
        assertTrue(store.dropOldestBlock())
        assertEquals(4800L, store.oldestAudibleSample48k)
        val sink = FakeSink()
        val original = segment(1, end = 5760).copy(preSkipSamples48k = 12_000)
        assertEquals(OpusMemorySave.Result.Saved(5, 960),
            OpusMemorySave(store, { listOf(original) }, sink)
                .save("blackbox_cut_delay.ogg") { it })
        val parsed = OggTestParser.parse(sink.bytes.toByteArray())
        val head = parsed.packets.first()
        assertEquals(3840, (head[10].toInt() and 255) or ((head[11].toInt() and 255) shl 8))
        assertEquals(4800L, parsed.pages.last().granule)
    }

    /** Oracle: a full one-minute manual window saves every new packet with bounded pre-roll. */
    @Test fun fullManualWindowSavesAtEveryPacketFromTwoToFourSecondsPastLimit() {
        val minute = 60L * 48_000L
        val store = OpusPacketBlockStore(blockSizeBytes = 256 * 1024,
            maxBytes = 4L * 1024 * 1024, encoderDelaySamples48k = 0,
            cutPreRollSamples48k = 3_840, initialRetentionSamples48k = minute,
            saveReserveBytes = 0, nanoTime = System::nanoTime)
        fun numberedPacket(index: Int) = byteArrayOf(0xf8.toByte(),
            index.toByte(), (index ushr 8).toByte())
        repeat(3_100) { index ->
            assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
                store.append(numberedPacket(index), 960, segmentId = 1))
        }
        for (index in 3_100..3_200) {
            assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
                store.append(numberedPacket(index), 960, segmentId = 1))
            val floor = store.retentionFloorSample48k
            assertEquals((index + 1L) * 960L - minute, floor)
            assertEquals(floor, store.oldestAudibleSample48k)
            for (live in listOf(false, true)) {
                val sink = FakeSink()
                val result = OpusMemorySave(store,
                    { listOf(segment(1, end = (index + 1L) * 960L)) }, sink)
                    .save("blackbox_${if (live) "live" else "manual"}.ogg",
                        followUntilStopped = live,
                        minimumAudibleSample48k = floor) { it }
                assertEquals("packet $index live=$live",
                    OpusMemorySave.Result.Saved(3_004, minute), result)
                val parsed = OggTestParser.parse(sink.bytes.toByteArray())
                assertArrayEquals("packet $index live=$live",
                    numberedPacket((floor / 960L).toInt() - 4), parsed.packets[2])
                val head = parsed.packets.first()
                assertEquals(3_840,
                    (head[10].toInt() and 255) or ((head[11].toInt() and 255) shl 8))
                assertEquals(minute + 3_840L, parsed.pages.last().granule)
            }
        }
    }

    /** Oracle: a short gap never becomes negative when the next segment adds pre-roll. */
    @Test fun restartPreRollCannotMakeSilenceNegative() {
        val store = store()
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
        store.appendGap(100, OpusPacketBlockStore.GapReason.PAUSE)
        store.append(packet, 960, segmentId = 2, captureEndSample48k = 1396)
        val sink = FakeSink()
        val result = OpusMemorySave(store, { listOf(segment(1), segment(2, 2, 1396)) }, sink)
            .save("blackbox_restart.ogg") { it }

        assertEquals(OpusMemorySave.Result.Saved(2, 1396), result)
        val parsed = OggTestParser.parse(sink.bytes.toByteArray())
        assertEquals(4, parsed.packets.size) // no negative or spurious silence packet
        assertEquals(1708L, parsed.pages.last().granule)
    }

    /** Oracle: the next window is pinned while the current window's final item remains unread. */
    @Test fun catchUpPinsNextWindowBeforeConsumingCurrentLastItem() {
        val store = store()
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
        val sink = FakeSink()
        var calls = 0
        val result = OpusMemorySave(store, { listOf(segment(1, end = 1608)) }, sink)
            .save("blackbox_catchup.ogg") { end ->
                if (calls++ == 0) {
                    assertEquals(648L, end)
                    store.append(packet, 960, segmentId = 1, captureEndSample48k = 1608)
                    null
                } else end
            }

        assertEquals(OpusMemorySave.Result.Saved(2, 1608), result)
        assertEquals(4, OggTestParser.parse(sink.bytes.toByteArray()).packets.size)
    }

    /** Oracle: sealing capture cannot publish before packets emitted by the final drain arrive. */
    @Test fun freezeCopiesLateEosPacketBeforePublishing() {
        val store = store()
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
        val sink = FakeSink()
        var drained = false
        val result = OpusMemorySave(store, { listOf(segment(1, end = 1608)) }, sink)
            .save("blackbox_eos.ogg", sourceDrained = { drained }, mustDrainToEos = true) { boundary ->
                assertEquals(648L, boundary)
                store.append(packet, 960, segmentId = 1, captureEndSample48k = 1608)
                drained = true
                648L
            }

        assertEquals(OpusMemorySave.Result.Saved(2, 648), result)
        assertEquals(4, OggTestParser.parse(sink.bytes.toByteArray()).packets.size)
    }

    /** Oracle: disk failure deletes the partial row but never clears retained packet memory. */
    @Test fun diskFailureAbortsPartialAndPreservesMemory() {
        val store = store()
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
        val sink = FakeSink(failOnWrite = true)
        val result = OpusMemorySave(store, { listOf(segment(1)) }, sink)
            .save("blackbox_disk.ogg") { it }

        assertEquals(OpusMemorySave.Result.Failed(OpusMemorySave.FailureReason.STORAGE), result)
        assertTrue(sink.deleted)
        assertTrue(store.budgetedBytes > 0)
        assertNotNull(store.pinWindow())
    }

    /** Oracle: a reset mid-save cannot publish packets from a former session. */
    @Test fun clearMidSaveAbortsPartialWithSessionReason() {
        val store = store()
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
        val sink = FakeSink()
        val result = OpusMemorySave(store, { listOf(segment(1)) }, sink)
            .save("blackbox_reset.ogg") {
                store.clear()
                null
            }

        assertEquals(OpusMemorySave.Result.Failed(OpusMemorySave.FailureReason.SESSION_RESET), result)
        assertTrue(sink.deleted)
        assertFalse(sink.finished)
    }

    /** Oracle: the existing recovery code retains complete pages from this new save format. */
    @Test fun interruptedSaveKeepsItsCompleteOggPrefix() {
        val store = store()
        repeat(5) { index -> store.append(packet, 960, segmentId = 1,
            captureEndSample48k = (index + 1L) * 960) }
        val sink = FakeSink()
        assertTrue(OpusMemorySave(store, { listOf(segment(1, end = 4800)) }, sink)
            .save("blackbox_repair.ogg") { it } is OpusMemorySave.Result.Saved)
        val complete = sink.bytes.toByteArray()
        val file = java.nio.file.Files.createTempFile("opus-memory-repair", ".ogg").toFile()
        try {
            file.writeBytes(complete.copyOf(complete.size - 5))
            RandomAccessFile(file, "rw").use {
                assertEquals(OggTailRepair.Result.TRUNCATED, OggTailRepair.repair(it.channel))
            }
            val repaired = OggTestParser.parse(file.readBytes())
            assertEquals(1, repaired.pages.map { it.serial }.distinct().size)
            assertTrue(repaired.packets.size >= 4) // headers plus complete audio before torn EOS
        } finally { file.delete() }
    }

    /** Oracle: a fixed end wins against ten newly arriving packets without waiting for idle. */
    @Test fun acceleratedCaptureAtRolloverSavesEveryTime() {
        repeat(150) { trial ->
            val store = store()
            store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
            val sink = FakeSink()
            val result = OpusMemorySave(store, { listOf(segment(1, end = 10_248)) }, sink,
                catchUpTimeoutNanos = java.util.concurrent.TimeUnit.SECONDS.toNanos(2))
                .save("blackbox_race_$trial.ogg", sourceDrained = { false }) { copied ->
                    assertEquals(648L, copied)
                    repeat(10) { index -> store.append(packet, 960, segmentId = 1,
                        captureEndSample48k = 648L + (index + 1L) * 960) }
                    copied
                }
            assertEquals("trial $trial", OpusMemorySave.Result.Saved(1, 648), result)
            assertEquals(960L, OggTestParser.parse(sink.bytes.toByteArray()).pages.last().granule)
        }
    }

    /** Oracle: subframe gaps are placed on the capture clock and the final audio packet survives. */
    @Test fun oneHundredFiftyShortGapsDoNotAccumulateFrameErrorOrTrimTail() {
        val store = OpusPacketBlockStore(blockSizeBytes = 128, maxBytes = 32768,
            saveReserveBytes = 0, allocationPageBytes = 1, nanoTime = System::nanoTime)
        val lastPacket = byteArrayOf(0xf8.toByte(), 0x33, 0x44)
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
        var end = 648L
        repeat(150) { index ->
            store.appendGap(100, OpusPacketBlockStore.GapReason.PAUSE)
            end += 100 + 960
            store.append(if (index == 149) lastPacket else packet, 960,
                segmentId = index + 2L, captureEndSample48k = end)
        }
        val sink = FakeSink()
        val result = OpusMemorySave(store,
            { (1L..151L).map { segment(it, end = end) } }, sink)
            .save("blackbox_gaps.ogg") { it }
        assertTrue(result.toString(), result is OpusMemorySave.Result.Saved)
        val parsed = OggTestParser.parse(sink.bytes.toByteArray())
        val head = parsed.packets.first()
        val skip = (head[10].toInt() and 255) or ((head[11].toInt() and 255) shl 8)
        assertTrue(kotlin.math.abs(parsed.pages.last().granule - skip - end) < 960)
        assertTrue(parsed.packets.drop(2).any { it.contentEquals(lastPacket) })
    }

    /** Oracle: a source that never reaches the saver fails before any seal or publication. */
    @Test fun neverCaughtUpHasItsOwnDeadline() {
        val store = store()
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
        val sink = FakeSink()
        val result = OpusMemorySave(store, { listOf(segment(1)) }, sink,
            catchUpTimeoutNanos = 1).save("blackbox_never.ogg") { null }
        assertEquals(OpusMemorySave.Result.Failed(OpusMemorySave.FailureReason.CATCH_UP_TIMEOUT), result)
        assertTrue(sink.deleted)
    }

    /** Oracle: a leading 100-sample gap survives the Opus frame grid and encoder pre-skip. */
    @Test fun leadingGapHasExactDurationAfterHeaderSkip() {
        val store = store()
        store.appendGap(100, OpusPacketBlockStore.GapReason.PAUSE)
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 748)
        val sink = FakeSink()
        val result = OpusMemorySave(store, { listOf(segment(1, first = 1, end = 748)) }, sink)
            .save("blackbox_leading.ogg") { it }
        assertEquals(OpusMemorySave.Result.Saved(1, 748), result)
        val parsed = OggTestParser.parse(sink.bytes.toByteArray())
        val head = parsed.packets.first()
        val skip = (head[10].toInt() and 255) or ((head[11].toInt() and 255) shl 8)
        assertEquals(1172, skip)
        assertEquals(1920L, parsed.pages.last().granule)
        assertEquals(2, parsed.packets.size - 2) // one silence frame, then actual audio
        assertArrayEquals(packet, parsed.packets.last())
    }

    /** Oracle: EOS becoming true while it appends its tail cannot make save silently omit it. */
    @Test fun drainedSignalBeforeNextPinCopiesLateTail() {
        val store = store()
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
        var drainChecks = 0
        val sink = FakeSink()
        val result = OpusMemorySave(store, { listOf(segment(1, end = 1608)) }, sink)
            .save("blackbox_late_tail.ogg", sourceDrained = {
                if (drainChecks++ == 0)
                    store.append(packet, 960, segmentId = 1, captureEndSample48k = 1608)
                true
            }, mustDrainToEos = true) { 1608L }
        assertEquals(OpusMemorySave.Result.Saved(2, 1608), result)
        assertEquals(4, OggTestParser.parse(sink.bytes.toByteArray()).packets.size)
    }

    /** Oracle: a fixed end 100 ms before the pinned end excludes whole later packets. */
    @Test fun earlyFixedEndTrimsPacketsInsteadOfFailingTimeline() {
        val store = store()
        repeat(10) { index -> store.append(packet, 960, segmentId = 1,
            captureEndSample48k = 648L + index * 960) }
        val sink = FakeSink()
        val result = OpusMemorySave(store, { listOf(segment(1, end = 9288)) }, sink)
            .save("blackbox_early.ogg") { it - 4800 }
        assertEquals(OpusMemorySave.Result.Saved(5, 4488), result)
        assertEquals(7, OggTestParser.parse(sink.bytes.toByteArray()).packets.size)
    }

    /** Oracle: dropping the final priming packet still closes the file and reports the loss. */
    @Test fun finalDroppedPrimingPacketDoesNotFailSave() {
        val store = store()
        store.append(packet, 960, segmentId = 1, captureEndSample48k = 648)
        var end = 648L
        repeat(5) { index ->
            store.appendGap(100, OpusPacketBlockStore.GapReason.PAUSE)
            end += 748
            store.append(packet, 960, segmentId = index + 2L, captureEndSample48k = end)
        }
        val sink = FakeSink()
        val result = OpusMemorySave(store,
            { (1L..6L).map { id -> segment(id, first = (id - 1) * 2, end = end) } }, sink)
            .save("blackbox_final_priming.ogg") { it }
        assertEquals(OpusMemorySave.Result.Saved(5, end, 1, 648), result)
        assertTrue(sink.finished)
    }
}
