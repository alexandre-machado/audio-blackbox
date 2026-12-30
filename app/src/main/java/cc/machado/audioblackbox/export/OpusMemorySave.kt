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
        STORAGE, CATCH_UP_TIMEOUT, SOURCE }
    sealed interface Result {
        data class Saved(val packetsCopied: Long, val audibleSamples48k: Long) : Result
        data class Failed(val reason: FailureReason) : Result
    }

    init {
        require(OpusPacket.samples(silencePacket) == 960)
        require(catchUpTimeoutNanos > 0)
    }

    /**
     * [freezeWhenCaughtUp] receives the end already pinned. It may atomically stop capture and
     * return its final 48 kHz boundary, or return null while capture is still ahead. It must not
     * publish a preference or perform I/O. The pin for a newer window is acquired before the
     * final item of the current window is consumed, so a live writer cannot lose its cursor.
     * Live callers pass [sourceDrained] so the EOS packets are copied before publication.
     */
    fun save(displayName: String, sourceDrained: () -> Boolean = { true },
        freezeWhenCaughtUp: (Long) -> Long?): Result {
        require(displayName.startsWith("blackbox_") && displayName.endsWith(".ogg"))
        var pin: OpusPacketBlockStore.Pin? = store.pinWindow()
            ?: return Result.Failed(FailureReason.EMPTY)
        val generation = checkNotNull(pin).window.sessionGeneration
        val initialAudible = checkNotNull(pin).window.audibleStartSample48k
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
        var pendingGap = 0L
        var priorSegment: Long? = null
        val segmentCache = HashMap<Long, OpusMemoryWorker.Segment>()
        var boundary: Long? = null
        val startedNanos = System.nanoTime()
        var cursor = checkNotNull(pin).window.firstSequence
        try {
            target = sink.openStreaming(displayName, StreamingOpusWriter.MIME_TYPE)
            target.prepare() // registers recovery before the first Ogg header or packet
            while (true) {
                val current = checkNotNull(pin)
                val window = current.window
                var nextPin: OpusPacketBlockStore.Pin? = null
                while (cursor < window.nextSequence) {
                    if (cursor == window.nextSequence - 1) {
                        // Keep this last item unread until either the boundary is fixed or the
                        // next window is pinned. This closes the lapping race at every rollover.
                        while (true) {
                            if (boundary == null) boundary = freezeWhenCaughtUp(window.endSample48k)
                            if (boundary != null && boundary <= window.endSample48k &&
                                sourceDrained() && store.nextPacketSequence == window.nextSequence) break
                            nextPin = store.pinWindow(window.nextSequence, generation)
                            if (nextPin != null) break
                            if (System.nanoTime() - startedNanos >= catchUpTimeoutNanos)
                                throw CatchUpTimeout()
                            store.awaitSequence(generation, window.nextSequence, 1000)
                        }
                        if (nextPin != null) activePins.set(listOf(current, nextPin))
                    }
                    val item = checkNotNull(current.readNext())
                    check(item.sequence == cursor++) { "Opus save cursor changed" }
                    when (item) {
                        is OpusPacketBlockStore.Item.Gap -> {
                            pendingGap += item.endSample48k - item.startSample48k
                        }
                        is OpusPacketBlockStore.Item.Packet -> {
                            try {
                                val segment = segmentCache[item.segmentId]
                                    ?: segments().firstOrNull { it.id == item.segmentId }
                                        ?.also { segmentCache[item.segmentId] = it }
                                    ?: throw MissingSegment()
                                if (writer == null) {
                                    val cut = (initialAudible - item.startSample48k).coerceAtLeast(0)
                                    // Encoder priming belongs to the segment's original first
                                    // packet. After a cut, those packets are gone: only the
                                    // retained pre-roll before the audible start is skipped.
                                    val skip = if (item.sequence == segment.firstSequence)
                                        maxOf(segment.preSkipSamples48k.toLong(), cut) else cut
                                    check(skip in 0..65_535) { "Opus cut pre-roll exceeds header" }
                                    writer = OggOpusWriter(checkNotNull(target).outputStream, segment.channels,
                                        48_000, skip.toInt())
                                    // Any leading gap precedes the first decodable packet.
                                    pendingGap = 0
                                } else {
                                    val preRoll = if (priorSegment != item.segmentId)
                                        segment.preSkipSamples48k.toLong() else 0L
                                    writeSilence(checkNotNull(writer), (pendingGap - preRoll).coerceAtLeast(0))
                                    pendingGap = 0
                                }
                                checkNotNull(writer).writePacket(item.bytes) // duration comes from TOC
                                priorSegment = item.segmentId
                                packets++
                            } finally { item.bytes.fill(0) }
                        }
                    }
                }
                check(store.sessionGeneration == generation) { "Opus save session reset" }
                current.close()
                if (nextPin == null && boundary != null && boundary <= window.endSample48k &&
                    sourceDrained() && store.nextPacketSequence == window.nextSequence) break
                pin = checkNotNull(nextPin)
                activePins.set(listOf(checkNotNull(pin)))
            }
            val ogg = writer ?: throw EmptyMemory()
            writeSilence(ogg, pendingGap)
            check(store.sessionGeneration == generation) { "Opus save session reset" }
            val audible = (checkNotNull(boundary) - initialAudible).coerceAtLeast(0)
            ogg.finish(audible)
            check(store.sessionGeneration == generation) { "Opus save session reset" }
            checkNotNull(target).finish()
            checkNotNull(target).refinalizeMetadata()
            return Result.Saved(packets, audible)
        } catch (failure: Throwable) {
            runCatching { target?.abortAndDelete() }
            val reason = when {
                store.sessionGeneration != generation -> FailureReason.SESSION_RESET
                failure is EmptyMemory -> FailureReason.EMPTY
                failure is CatchUpTimeout -> FailureReason.CATCH_UP_TIMEOUT
                failure is MissingSegment -> FailureReason.MISSING_SEGMENT
                failure is IllegalArgumentException -> FailureReason.INVALID_PACKET
                failure is IOException -> FailureReason.STORAGE
                else -> FailureReason.SOURCE
            }
            return Result.Failed(reason)
        } finally {
            keeper.shutdownNow()
            activePins.get().forEach { runCatching { it.close() } }
            runCatching { pin?.close() }
        }
    }

    private fun writeSilence(writer: OggOpusWriter, durationSamples48k: Long) {
        // Opus permits whole packets only. Round down the remainder (<20 ms) instead of adding
        // an unrequested packet or a negative interval when restart pre-roll covers the gap.
        repeat((durationSamples48k / 960).toInt()) { writer.writePacket(silencePacket) }
    }

    private class EmptyMemory : IllegalStateException()
    private class CatchUpTimeout : IllegalStateException()
    private class MissingSegment : IllegalStateException()
}
