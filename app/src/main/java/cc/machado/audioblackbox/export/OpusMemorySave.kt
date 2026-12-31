package cc.machado.audioblackbox.export

import cc.machado.audioblackbox.audio.OpusMemoryWorker
import cc.machado.audioblackbox.audio.OpusPacketBlockStore
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Copies retained Opus packets into one recoverable Ogg stream, off the capture thread. */
internal class OpusMemorySave(
    private val store: OpusPacketBlockStore,
    private val segments: () -> List<OpusMemoryWorker.Segment>,
    private val sink: StreamingExportSink,
    private val silencePacket: ByteArray = byteArrayOf(0xf8.toByte(), 0xff.toByte(), 0xfe.toByte()),
    private val catchUpTimeoutNanos: Long = TimeUnit.SECONDS.toNanos(30),
) {
    enum class FailureReason { EMPTY, SESSION_RESET, MISSING_SEGMENT, INVALID_PACKET,
        STORAGE, CATCH_UP_TIMEOUT, CLEANUP_FAILED, TIMELINE, SOURCE }
    sealed interface Result {
        data class Saved(val packetsCopied: Long, val audibleSamples48k: Long,
            val primingPacketsDropped: Long = 0,
            val primingAudioSamplesDropped48k: Long = 0) : Result
        data class Failed(val reason: FailureReason) : Result
    }

    init {
        require(OpusPacket.samples(silencePacket) == 960)
        require(catchUpTimeoutNanos > 0)
    }

    /**
     * [freezeWhenCaughtUp] receives the end already pinned. It may atomically stop capture and
     * return its final 48 kHz boundary, fix a boundary while capture continues, or return null
     * while capture is still ahead. It must not publish a preference or perform I/O. The pin for
     * a newer window is acquired before the final item of the current window is consumed.
     * A format switch passes [mustDrainToEos] and [sourceDrained] to copy the sealed codec tail;
     * a concurrent save ends at its fixed boundary regardless of later capture.
     */
    fun save(displayName: String, sourceDrained: () -> Boolean = { true },
        mustDrainToEos: Boolean = false,
        followUntilStopped: Boolean = false,
        minimumAudibleSample48k: Long = 0L,
        onPrepared: () -> Unit = {},
        onBytesWritten: (Long) -> Unit = {},
        onSavedAt: (Long) -> Unit = {},
        freezeWhenCaughtUp: (Long) -> Long?): Result {
        require(displayName.startsWith("blackbox_") && displayName.endsWith(".ogg"))
        var pin: OpusPacketBlockStore.Pin? = store.pinWindow()
            ?: return Result.Failed(FailureReason.EMPTY)
        val generation = checkNotNull(pin).window.sessionGeneration
        val initialAudible = maxOf(checkNotNull(pin).window.audibleStartSample48k,
            minimumAudibleSample48k)
        val activePins = AtomicReference<List<OpusPacketBlockStore.Pin>>(listOf(checkNotNull(pin)))
        val keeper = Executors.newSingleThreadScheduledExecutor { action ->
            Thread(action, "Opus-save-pin-keeper").apply { isDaemon = true }
        }
        keeper.scheduleAtFixedRate({
            activePins.get().forEach { runCatching { it.keepAlive() } }
        }, 0, 5, TimeUnit.SECONDS)
        var target: StreamingExportTarget? = null
        var writer: OggOpusWriter? = null
        var packets = 0L
        var bytesWritten = 0L
        var primingPacketsDropped = 0L
        var primingAudioSamplesDropped48k = 0L
        var emittedSamples48k = 0L
        var headerSkip48k = 0L
        var priorSegment: Long? = null
        val segmentCache = HashMap<Long, OpusMemoryWorker.Segment>()
        var boundary: Long? = null
        var catchUpStartedNanos: Long? = null
        var drainStartedNanos: Long? = null
        var reachedFixedEnd = false
        var cursor = checkNotNull(pin).window.firstSequence
        fun checkDeadline() {
            if (followUntilStopped && boundary == null) return
            val since = if (boundary == null) catchUpStartedNanos else drainStartedNanos
            if (since != null && System.nanoTime() - since >= catchUpTimeoutNanos)
                throw CatchUpTimeout()
        }
        fun padTo(captureEnd48k: Long, nextPacketSamples48k: Int = 0, final: Boolean = false) {
            val ogg = writer ?: return
            if (!final && captureEnd48k <= initialAudible) return
            val wanted = headerSkip48k + (captureEnd48k - initialAudible).coerceAtLeast(0)
            while (if (final) emittedSamples48k < wanted
                else emittedSamples48k + nextPacketSamples48k + 960 <= wanted) {
                ogg.writePacket(silencePacket)
                emittedSamples48k += 960
            }
        }
        try {
            target = sink.openStreaming(displayName, StreamingOpusWriter.MIME_TYPE)
            target.prepare() // registers recovery before the first Ogg header or packet
            onPrepared()
            while (true) {
                val current = checkNotNull(pin)
                val window = current.window
                var nextPin: OpusPacketBlockStore.Pin? = null
                var askedThisWindow = false
                if (!mustDrainToEos && boundary == null) {
                    boundary = freezeWhenCaughtUp(window.endSample48k)
                    askedThisWindow = true
                }
                while (cursor < window.nextSequence) {
                    checkDeadline()
                    if (cursor == window.nextSequence - 1) {
                        // Keep this last item unread until either the boundary is fixed or the
                        // next window is pinned. This closes the lapping race at every rollover.
                        while (true) {
                            if (boundary == null && (!askedThisWindow || followUntilStopped)) {
                                boundary = freezeWhenCaughtUp(window.endSample48k)
                                askedThisWindow = true
                                if (boundary != null) drainStartedNanos = System.nanoTime()
                                else if (catchUpStartedNanos == null)
                                    catchUpStartedNanos = System.nanoTime()
                            }
                            if (boundary != null && !mustDrainToEos &&
                                window.endSample48k >= checkNotNull(boundary)) break
                            if (boundary == null && catchUpStartedNanos == null)
                                catchUpStartedNanos = System.nanoTime()
                            // A fixed save end is independent of later capture. After EOS, the
                            // store can also align the final packet without appending a sequence.
                            val drained = boundary != null && mustDrainToEos && sourceDrained()
                            nextPin = store.pinWindow(window.nextSequence, generation)
                            if (nextPin != null) break
                            if (drained &&
                                store.endSample48k >= checkNotNull(boundary)) break
                            if (boundary != null && drainStartedNanos == null)
                                drainStartedNanos = System.nanoTime()
                            checkDeadline()
                            store.awaitSequence(generation, window.nextSequence, 1000)
                        }
                        if (nextPin != null) activePins.set(listOf(current, nextPin))
                    }
                    val item = checkNotNull(current.readNext())
                    check(item.sequence == cursor++) { "Opus save cursor changed" }
                    when (item) {
                        is OpusPacketBlockStore.Item.Gap -> Unit
                        is OpusPacketBlockStore.Item.Packet -> {
                            try {
                                if (minimumAudibleSample48k > window.audibleStartSample48k &&
                                    item.endSample48k <= initialAudible - 3_840L) continue
                                if (boundary != null && !mustDrainToEos &&
                                    item.startSample48k >= checkNotNull(boundary)) {
                                    reachedFixedEnd = true
                                } else {
                                    val segment = segmentCache[item.segmentId]
                                    ?: segments().firstOrNull { it.id == item.segmentId }
                                        ?.also { segmentCache[item.segmentId] = it }
                                    ?: throw MissingSegment()
                                if (writer == null) {
                                    val cut = (initialAudible - item.startSample48k).coerceAtLeast(0)
                                    // Encoder priming belongs to the segment's original first
                                    // packet. After a cut, those packets are gone: only the
                                    // retained pre-roll before the audible start is skipped.
                                    val leadingGap = (item.startSample48k - initialAudible).coerceAtLeast(0)
                                    val skip = if (leadingGap > 0 && item.sequence == segment.firstSequence)
                                        segment.preSkipSamples48k.toLong() +
                                            (960 - leadingGap % 960) % 960
                                    else if (leadingGap > 0) (960 - leadingGap % 960) % 960
                                    else if (item.sequence == segment.firstSequence)
                                        maxOf(segment.preSkipSamples48k.toLong(), cut) else cut
                                    check(skip in 0..65_535) { "Opus cut pre-roll exceeds header" }
                                    headerSkip48k = skip
                                    val destination = checkNotNull(target).outputStream
                                    val counted = object : java.io.OutputStream() {
                                        override fun write(value: Int) {
                                            destination.write(value)
                                            bytesWritten++
                                        }
                                        override fun write(bytes: ByteArray, offset: Int, length: Int) {
                                            destination.write(bytes, offset, length)
                                            bytesWritten += length
                                        }
                                        override fun flush() = destination.flush()
                                    }
                                    writer = OggOpusWriter(counted, segment.channels,
                                        48_000, skip.toInt())
                                }
                                    val duration = OpusPacket.samples(item.bytes)
                                val wantedEnd = headerSkip48k +
                                    (item.endSample48k - initialAudible).coerceAtLeast(0)
                                // Independent codec sessions have unskippable priming in a
                                // single Ogg stream. Drop an initial priming packet only when
                                // its accumulated surplus is already a whole Opus frame.
                                if (priorSegment != null && priorSegment != item.segmentId &&
                                    emittedSamples48k + duration - wantedEnd >= 960) {
                                    priorSegment = item.segmentId
                                    primingPacketsDropped++
                                    primingAudioSamplesDropped48k +=
                                        (duration - segment.preSkipSamples48k).coerceAtLeast(0)
                                } else {
                                    padTo(item.endSample48k, duration)
                                    checkNotNull(writer).writePacket(item.bytes) // duration comes from TOC
                                    onBytesWritten(bytesWritten)
                                    emittedSamples48k += duration
                                    priorSegment = item.segmentId
                                    packets++
                                }
                                }
                            } finally { item.bytes.fill(0) }
                        }
                    }
                    if (boundary != null && !mustDrainToEos &&
                        item.endSample48k >= checkNotNull(boundary)) {
                        reachedFixedEnd = true
                        break
                    }
                }
                check(store.sessionGeneration == generation) { "Opus save session reset" }
                current.close()
                var drainedAfterCopy = false
                if (!reachedFixedEnd && mustDrainToEos && nextPin == null && boundary != null) {
                    drainedAfterCopy = sourceDrained()
                    nextPin = store.pinWindow(window.nextSequence, generation)
                    if (nextPin != null) activePins.set(listOf(nextPin))
                }
                if (reachedFixedEnd || (mustDrainToEos && nextPin == null && boundary != null &&
                    drainedAfterCopy && store.endSample48k >= checkNotNull(boundary))) {
                    nextPin?.close()
                    break
                }
                pin = checkNotNull(nextPin)
                activePins.set(listOf(checkNotNull(pin)))
            }
            val ogg = writer ?: throw EmptyMemory()
            check(store.sessionGeneration == generation) { "Opus save session reset" }
            val audible = (checkNotNull(boundary) - initialAudible).coerceAtLeast(0)
            padTo(checkNotNull(boundary), final = true)
            check(emittedSamples48k - headerSkip48k - audible <= 1920) {
                "Opus timeline would trim captured audio before the final page"
            }
            ogg.finish(audible)
            onBytesWritten(bytesWritten)
            check(store.sessionGeneration == generation) { "Opus save session reset" }
            checkNotNull(target).finish()
            checkNotNull(target).refinalizeMetadata()
            onSavedAt(checkNotNull(boundary))
            return Result.Saved(packets, audible, primingPacketsDropped,
                primingAudioSamplesDropped48k)
        } catch (failure: Throwable) {
            val cleanupFailed = runCatching {
                if (followUntilStopped && packets > 0) target?.close()
                else target?.abortAndDelete()
            }.isFailure
            val reason = when {
                cleanupFailed -> FailureReason.CLEANUP_FAILED
                store.sessionGeneration != generation -> FailureReason.SESSION_RESET
                failure is EmptyMemory -> FailureReason.EMPTY
                failure is CatchUpTimeout -> FailureReason.CATCH_UP_TIMEOUT
                failure is MissingSegment -> FailureReason.MISSING_SEGMENT
                failure is IllegalArgumentException -> FailureReason.INVALID_PACKET
                failure is IOException -> FailureReason.STORAGE
                failure is IllegalStateException && failure.message?.startsWith("Opus timeline") == true ->
                    FailureReason.TIMELINE
                else -> FailureReason.SOURCE
            }
            return Result.Failed(reason)
        } finally {
            keeper.shutdownNow()
            writer?.wipe()
            activePins.get().forEach { runCatching { it.close() } }
            runCatching { pin?.close() }
        }
    }

    private class EmptyMemory : IllegalStateException()
    private class CatchUpTimeout : IllegalStateException()
    private class MissingSegment : IllegalStateException()
}
