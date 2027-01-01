package cc.machado.audioblackbox.audio

import android.os.SystemClock
import cc.machado.audioblackbox.export.OpusPacket
import cc.machado.audioblackbox.export.OpusUnavailableException
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A codec session belongs only to the worker thread. No method here is called by capture. */
internal interface OpusCodecSession : AutoCloseable {
    val preSkipSamples48k: Int
    val outputChannels: Int
    fun feed(pcm: ByteArray, offset: Int, length: Int, packet: (ByteArray) -> Unit)
    fun poll(packet: (ByteArray) -> Unit)
    fun finish(packet: (ByteArray) -> Unit)
    /** Time spent waiting for a save reader is not codec work. */
    fun excludeReaderWait(nanos: Long) = Unit
}

/**
 * An inactive, opt-in PR-2 component. No service or capture route constructs it yet.
 * The queue keeps submitted PCM until corresponding packets have been stored. On codec failure,
 * ready packets stay in [store] and the unacknowledged PCM remains in [queue].
 */
internal class OpusMemoryWorker(
    private val config: AudioConfig,
    val store: OpusPacketBlockStore,
    private val queue: OpusPcmQueue = OpusPcmQueue(config),
    private val codecFactory: (AudioConfig) -> OpusCodecSession = ::AndroidOpusCodecSession,
    private val nanoTime: () -> Long = SystemClock::elapsedRealtimeNanos,
    private val codecIdleLimitNanos: Long = TimeUnit.SECONDS.toNanos(5),
) : AutoCloseable {
    enum class Failure { QUEUE_FULL, CODEC_UNAVAILABLE, CODEC_CREATE_FAILED, CODEC_FAILED,
        CODEC_TIMEOUT, STORE_REFUSED, SESSION_RESET }
    data class Status(
        val failure: Failure?,
        val pendingPcmBytes: Int,
        val latestCaptureToPacketNanos: Long?,
        val maximumCaptureToPacketNanos: Long?,
        val finished: Boolean,
        val lastOfferResult: OpusPcmQueue.OfferResult,
        val waitingForReader: Boolean,
        val lastStoreRefusal: OpusPacketBlockStore.AppendResult?,
    )
    data class Segment(val id: Long, val firstSequence: Long, val preSkipSamples48k: Int,
        val channels: Int, val captureStartSample48k: Long, val captureEndSample48k: Long)

    private class StoreRefused(val result: OpusPacketBlockStore.AppendResult) : IOException(result.name)
    private val terminated = CountDownLatch(1)
    private var thread: Thread? = null
    private var codec: OpusCodecSession? = null
    private var currentSegment: Segment? = null
    private val segmentRecords = ArrayList<Segment>()
    private var segmentId = 0L
    private var segmentAudioStart48k = 0L
    private var segmentOutputSamples48k = 0L
    private var segmentCaptureStart48k = 0L
    private var currentFeedCaptureEnd48k = 0L
    private var deferredSlot: OpusPcmQueue.Slot? = null
    private var pendingPacketDuration48k = 0
    private var pendingPacketCaptureEnd48k = 0L
    private var pendingGapEnd48k: Long? = null
    private var lastProcessedCaptureEnd48k = 0L
    private var lastProcessedAudioEnd48k = 0L
    private var lastCodecProgressNanos = nanoTime()
    private var lastFeedNanos = nanoTime()
    init { store.claimWorker() }
    private val sessionGeneration = store.sessionGeneration
    @Volatile private var fatalFailure: Failure? = null
    @Volatile private var overflowed = false
    @Volatile private var finishRequested = false
    @Volatile private var stopRequested = false
    @Volatile private var done = false
    @Volatile private var latestLatency: Long? = null
    @Volatile private var maximumLatency: Long? = null
    @Volatile private var lastOfferResult = OpusPcmQueue.OfferResult.ADDED
    @Volatile private var lastStoreRefusal: OpusPacketBlockStore.AppendResult? = null
    @Volatile var pendingPacket: ByteArray? = null
        private set

    val segments: List<Segment> get() = synchronized(segmentRecords) {
        if (store.sessionGeneration != sessionGeneration) emptyList() else segmentRecords.toList()
    }
    val captureEndSample48k: Long get() = queue.lastCaptureSample48k
    fun snapshotPendingPcm(): List<OpusPcmQueue.PendingPcm> {
        check(fatalFailure != null || done || (thread != null && terminated.count == 0L) || stopRequested && thread == null) {
            "Pending PCM is still owned by the codec worker"
        }
        return queue.snapshotPending()
    }
    val status: Status get() = Status(fatalFailure ?: if (overflowed) Failure.QUEUE_FULL else null,
        queue.pendingPcmBytes, latestLatency, maximumLatency, done, lastOfferResult,
        pendingPacket != null || pendingGapEnd48k != null, lastStoreRefusal)

    /** Capture calls this only. No allocation, codec call, wait for space, disk or IPC. */
    fun offerPcm(pcm: ByteArray, offset: Int, length: Int,
        captureEndNanos: Long): OpusPcmQueue.OfferResult {
        val result = queue.offer(pcm, offset, length, captureEndNanos)
        if (result == OpusPcmQueue.OfferResult.FULL) overflowed = true
        lastOfferResult = result
        return result
    }

    /** A real missing interval in the capture timeline, with no fabricated audio bytes. */
    fun offerGap(durationSamples48k: Long,
        reason: OpusPacketBlockStore.GapReason): Boolean = queue.offerGap(durationSamples48k, reason)

    fun start() {
        check(thread == null)
        thread = Thread({
            try {
                while (!done && fatalFailure == null && !stopRequested) {
                    if (!pumpOnce()) try { queue.awaitWork(10) }
                    catch (_: InterruptedException) { if (!stopRequested) Thread.currentThread().interrupt() }
                }
            } finally {
                runCatching { codec?.close() }
                terminated.countDown()
            }
        }, "Opus-memory-encoder").apply { isDaemon = true; start() }
    }

    /** Nonblocking: the service can request stop even if a codec is slow or broken. */
    fun requestFinish(): OpusPcmQueue.Boundary {
        val boundary = queue.sealForFinish()
        finishRequested = true
        queue.wake()
        return boundary
    }
    fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = terminated.await(timeout, unit)

    /** One deterministic worker step; tests can drive it without a scheduler race. */
    fun pumpOnce(): Boolean {
        if (done || fatalFailure != null || stopRequested) return false
        try {
            check(store.sessionGeneration == sessionGeneration) { "Opus store session reset while worker active" }
            if (pendingPacket != null && !retryPendingPacket()) return false
            pendingGapEnd48k?.let {
                appendGapUntil(it)
                segmentAudioStart48k = lastProcessedAudioEnd48k
                return true
            }
            val slot = deferredSlot ?: queue.nextUnsubmitted()?.also { deferredSlot = it }
            if (slot != null) {
                val gap = slot.startSample48k - lastProcessedCaptureEnd48k
                if (gap > 0) {
                    finishSegment()
                    appendGapUntil(slot.startSample48k)
                    segmentAudioStart48k = lastProcessedAudioEnd48k
                }
                openSegmentIfNeeded(slot.startSample48k)
                val length = slot.length
                val end = slot.endSample48k
                val audioEnd = slot.audioEndSample48k
                currentFeedCaptureEnd48k = end
                val now = nanoTime()
                if (now - lastFeedNanos >= codecIdleLimitNanos) lastCodecProgressNanos = now
                lastFeedNanos = now
                deferredSlot = null
                checkNotNull(codec).feed(slot.bytes, 0, length, ::acceptPacket)
                lastProcessedCaptureEnd48k = end
                lastProcessedAudioEnd48k = audioEnd
                updateCaptureEnd(end)
                releaseConfirmedPcm()
                checkIdle()
                return true
            }
            // A refused interval must be sealed even if the full queue cannot accept another
            // slot yet. EOS releases codec lookahead, then the next accepted slot starts fresh.
            val rejectedEnd = queue.unacceptedTailEnd(lastProcessedCaptureEnd48k)
            if (rejectedEnd != null) {
                finishSegment()
                appendGapUntil(rejectedEnd)
                segmentAudioStart48k = lastProcessedAudioEnd48k
                return true
            }
            if (finishRequested) {
                finishSegment()
                done = true
                queue.stopAdmission(OpusPcmQueue.OfferResult.FINISHED)
                store.wakeReaders()
                return true
            }
            codec?.poll(::acceptPacket)
            return false
        } catch (t: Throwable) {
            if (stopRequested) return false
            fatalFailure = when (t) {
                is OpusUnavailableException -> Failure.CODEC_UNAVAILABLE
                is StoreRefused -> if (t.result == OpusPacketBlockStore.AppendResult.SESSION_RESET)
                    Failure.SESSION_RESET else Failure.STORE_REFUSED
                is CodecDeadlineExceeded -> Failure.CODEC_TIMEOUT
                else -> if (store.sessionGeneration != sessionGeneration) Failure.SESSION_RESET
                    else if (codec == null) Failure.CODEC_CREATE_FAILED else Failure.CODEC_FAILED
            }
            runCatching { codec?.close() }
            codec = null
            queue.stopAdmission(OpusPcmQueue.OfferResult.FAILED)
            store.wakeReaders()
            if (store.sessionGeneration != sessionGeneration)
                synchronized(segmentRecords) { segmentRecords.clear() }
            return false
        }
    }

    private fun openSegmentIfNeeded(captureStart48k: Long) {
        if (codec != null) return
        val created = codecFactory(config)
        codec = created
        segmentId++
        segmentOutputSamples48k = 0
        segmentCaptureStart48k = captureStart48k
        currentFeedCaptureEnd48k = captureStart48k
        lastCodecProgressNanos = nanoTime()
        lastFeedNanos = nanoTime()
        currentSegment = Segment(segmentId, store.nextPacketSequence,
            created.preSkipSamples48k, created.outputChannels, captureStart48k, captureStart48k)
        synchronized(segmentRecords) { segmentRecords.add(checkNotNull(currentSegment)) }
    }

    private fun acceptPacket(bytes: ByteArray) {
        val duration = OpusPacket.samples(bytes)
        val active = checkNotNull(codec)
        val nextOutputSamples = segmentOutputSamples48k + duration
        val captureEnd = (segmentCaptureStart48k +
            (nextOutputSamples - active.preSkipSamples48k).coerceAtLeast(0))
            .coerceIn(store.endSample48k, currentFeedCaptureEnd48k)
        var result = store.append(bytes, duration, segmentId,
            expectedGeneration = sessionGeneration, captureEndSample48k = captureEnd)
        if (result == OpusPacketBlockStore.AppendResult.SAVE_READER_LAG) {
            pendingPacket = bytes
            pendingPacketDuration48k = duration
            pendingPacketCaptureEnd48k = captureEnd
            lastStoreRefusal = result
            // The codec can still be inside feed(). Returning through its callback would lose
            // the rest of this accepted PCM slot. Only this worker waits; capture never does.
            do {
                val waitStart = nanoTime()
                try { queue.awaitReaderRetry(10) }
                finally {
                    val waited = (nanoTime() - waitStart).coerceAtLeast(0)
                    active.excludeReaderWait(waited)
                    lastCodecProgressNanos += waited
                }
                if (stopRequested) throw InterruptedException("Opus worker closed while reader was behind")
                result = store.append(bytes, duration, segmentId,
                    expectedGeneration = sessionGeneration, captureEndSample48k = captureEnd)
            } while (result == OpusPacketBlockStore.AppendResult.SAVE_READER_LAG)
        }
        if (result != OpusPacketBlockStore.AppendResult.ADDED) {
            lastStoreRefusal = result
            pendingPacket = bytes
            pendingPacketDuration48k = duration
            pendingPacketCaptureEnd48k = captureEnd
            throw StoreRefused(result)
        }
        bytes.fill(0)
        pendingPacket = null
        lastCodecProgressNanos = nanoTime()
        segmentOutputSamples48k += duration
        updateSegmentMetadata(active)
        queue.oldestSubmittedCaptureEndNanos()?.let { captured ->
            val latency = (nanoTime() - captured).coerceAtLeast(0)
            latestLatency = latency
            maximumLatency = maxOf(maximumLatency ?: 0, latency)
        }
        // The codec may still be reading the current slot after emitting an earlier packet.
        releaseConfirmedPcm()
    }

    private fun retryPendingPacket(): Boolean {
        val packet = pendingPacket ?: return true
        val result = store.append(packet, pendingPacketDuration48k, segmentId,
            expectedGeneration = sessionGeneration, captureEndSample48k = pendingPacketCaptureEnd48k)
        if (result == OpusPacketBlockStore.AppendResult.SAVE_READER_LAG) return false
        if (result != OpusPacketBlockStore.AppendResult.ADDED) {
            lastStoreRefusal = result
            throw StoreRefused(result)
        }
        segmentOutputSamples48k += pendingPacketDuration48k
        lastCodecProgressNanos = nanoTime()
        codec?.let(::updateSegmentMetadata)
        packet.fill(0)
        pendingPacket = null
        releaseConfirmedPcm()
        return true
    }

    private fun releaseConfirmedPcm() {
        val active = codec ?: return
        val confirmed = segmentAudioStart48k +
            (segmentOutputSamples48k - active.preSkipSamples48k).coerceAtLeast(0)
        queue.releaseThrough(minOf(confirmed, lastProcessedAudioEnd48k))
    }

    private fun finishSegment() {
        val active = codec ?: return
        active.finish(::acceptPacket)
        updateSegmentMetadata(active)
        val confirmed = segmentAudioStart48k +
            (segmentOutputSamples48k - active.preSkipSamples48k).coerceAtLeast(0)
        check(confirmed + active.preSkipSamples48k >= lastProcessedAudioEnd48k) {
            "Opus EOS omitted more than encoder delay"
        }
        val alignment = store.alignLastPacketEnd(lastProcessedCaptureEnd48k, sessionGeneration)
        if (alignment != OpusPacketBlockStore.AppendResult.ADDED) {
            lastStoreRefusal = alignment
            throw StoreRefused(alignment)
        }
        queue.releaseThrough(lastProcessedAudioEnd48k)
        active.close()
        codec = null
        currentSegment = null
    }

    private fun updateSegmentMetadata(active: OpusCodecSession) {
        val original = currentSegment ?: return
        val updated = original.copy(preSkipSamples48k = active.preSkipSamples48k,
            channels = active.outputChannels)
        currentSegment = updated
        synchronized(segmentRecords) { segmentRecords[segmentRecords.lastIndex] = updated }
    }

    private fun updateCaptureEnd(endSample48k: Long) {
        currentSegment?.let { original ->
            val updated = original.copy(captureEndSample48k = endSample48k)
            currentSegment = updated
            synchronized(segmentRecords) { segmentRecords[segmentRecords.lastIndex] = updated }
        }
    }

    private fun appendGapUntil(captureEndSample48k: Long) {
        val samples48k = captureEndSample48k - store.endSample48k
        check(samples48k >= 0) { "Opus packet clock passed capture" }
        if (samples48k == 0L) {
            lastProcessedCaptureEnd48k = captureEndSample48k
            pendingGapEnd48k = null
            return
        }
        pendingGapEnd48k = captureEndSample48k
        val reason = queue.reasonForGap(store.endSample48k, captureEndSample48k)
        val result = store.appendGap(samples48k, reason,
            expectedGeneration = sessionGeneration)
        if (result != OpusPacketBlockStore.AppendResult.ADDED) {
            lastStoreRefusal = result
            throw StoreRefused(result)
        }
        lastProcessedCaptureEnd48k = captureEndSample48k
        pendingGapEnd48k = null
    }

    private fun checkIdle() {
        if (nanoTime() - lastCodecProgressNanos >= codecIdleLimitNanos &&
            nanoTime() - lastFeedNanos < codecIdleLimitNanos) {
            throw CodecDeadlineExceeded()
        }
    }

    override fun close() {
        queue.stopAdmission(OpusPcmQueue.OfferResult.CLOSED)
        stopRequested = true
        thread?.interrupt()
        queue.wake()
        // A failed or stuck codec never makes service teardown wait or erase recoverable PCM.
    }

    /** Erase all retained audio only once no worker can publish another packet. */
    fun discard(timeout: Long, unit: TimeUnit): Boolean {
        close()
        if (thread != null && !terminated.await(timeout, unit)) return false
        if (thread == null) runCatching { codec?.close() }
        codec = null
        queue.clear()
        pendingPacket?.fill(0)
        pendingPacket = null
        store.clearIfGeneration(sessionGeneration)
        synchronized(segmentRecords) { segmentRecords.clear() }
        return true
    }
}

internal class CodecDeadlineExceeded : IOException("Opus codec exceeded progress deadline")
