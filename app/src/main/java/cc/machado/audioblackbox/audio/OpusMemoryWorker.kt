package cc.machado.audioblackbox.audio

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
    private val nanoTime: () -> Long = System::nanoTime,
    private val codecIdleLimitNanos: Long = TimeUnit.SECONDS.toNanos(5),
) : AutoCloseable {
    enum class Failure { QUEUE_FULL, CODEC_UNAVAILABLE, CODEC_CREATE_FAILED, CODEC_FAILED,
        CODEC_TIMEOUT, STORE_REFUSED }
    data class Status(
        val failure: Failure?,
        val pendingPcmBytes: Int,
        val latestCaptureToPacketNanos: Long?,
        val maximumCaptureToPacketNanos: Long?,
        val finished: Boolean,
    )
    data class Segment(val id: Long, val firstSequence: Long, val preSkipSamples48k: Int,
        val channels: Int)

    private class StoreRefused(val result: OpusPacketBlockStore.AppendResult) : IOException(result.name)
    private val terminated = CountDownLatch(1)
    private var thread: Thread? = null
    private var codec: OpusCodecSession? = null
    private var currentSegment: Segment? = null
    private val segmentRecords = ArrayList<Segment>()
    private var segmentId = 0L
    private var segmentAudioStart48k = 0L
    private var segmentOutputSamples48k = 0L
    private var lastProcessedCaptureEnd48k = 0L
    private var lastProcessedAudioEnd48k = 0L
    private var lastCodecProgressNanos = nanoTime()
    @Volatile private var fatalFailure: Failure? = null
    @Volatile private var overflowed = false
    @Volatile private var finishRequested = false
    @Volatile private var stopRequested = false
    @Volatile private var done = false
    @Volatile private var latestLatency: Long? = null
    @Volatile private var maximumLatency: Long? = null
    @Volatile var pendingPacket: ByteArray? = null
        private set

    val segments: List<Segment> get() = synchronized(segmentRecords) { segmentRecords.toList() }
    fun snapshotPendingPcm(): List<OpusPcmQueue.PendingPcm> {
        check(fatalFailure != null || done) { "Pending PCM is still owned by the codec worker" }
        return queue.snapshotPending()
    }
    val status: Status get() = Status(fatalFailure ?: if (overflowed) Failure.QUEUE_FULL else null,
        queue.pendingPcmBytes, latestLatency, maximumLatency, done)

    /** Capture calls this only. No allocation, codec call, wait for space, disk or IPC. */
    fun offerPcm(pcm: ByteArray, offset: Int, length: Int, captureEndNanos: Long): Boolean {
        val accepted = queue.offer(pcm, offset, length, captureEndNanos)
        if (!accepted) overflowed = true
        return accepted
    }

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
    fun requestFinish() { finishRequested = true; queue.wake() }
    fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = terminated.await(timeout, unit)

    /** One deterministic worker step; tests can drive it without a scheduler race. */
    fun pumpOnce(): Boolean {
        if (done || fatalFailure != null || stopRequested) return false
        try {
            val slot = queue.nextUnsubmitted()
            if (slot != null) {
                val gap = slot.startSample48k - lastProcessedCaptureEnd48k
                if (gap > 0) {
                    finishSegment()
                    appendGap(gap)
                    segmentAudioStart48k = lastProcessedAudioEnd48k
                }
                openSegmentIfNeeded()
                val length = slot.length
                val end = slot.endSample48k
                val audioEnd = slot.audioEndSample48k
                checkNotNull(codec).feed(slot.bytes, 0, length, ::acceptPacket)
                lastProcessedCaptureEnd48k = end
                lastProcessedAudioEnd48k = audioEnd
                releaseConfirmedPcm()
                checkIdle()
                return true
            }
            // A refused interval must be sealed even if the full queue cannot accept another
            // slot yet. EOS releases codec lookahead, then the next accepted slot starts fresh.
            val rejectedEnd = queue.unacceptedTailEnd(lastProcessedCaptureEnd48k)
            if (rejectedEnd != null) {
                finishSegment()
                appendGap(rejectedEnd - lastProcessedCaptureEnd48k)
                lastProcessedCaptureEnd48k = rejectedEnd
                segmentAudioStart48k = lastProcessedAudioEnd48k
                return true
            }
            if (finishRequested) {
                finishSegment()
                done = true
                return true
            }
            codec?.poll(::acceptPacket)
            checkIdle()
            return false
        } catch (t: Throwable) {
            fatalFailure = when (t) {
                is OpusUnavailableException -> Failure.CODEC_UNAVAILABLE
                is StoreRefused -> Failure.STORE_REFUSED
                is CodecDeadlineExceeded -> Failure.CODEC_TIMEOUT
                else -> if (codec == null) Failure.CODEC_CREATE_FAILED else Failure.CODEC_FAILED
            }
            runCatching { codec?.close() }
            codec = null
            return false
        }
    }

    private fun openSegmentIfNeeded() {
        if (codec != null) return
        val created = codecFactory(config)
        codec = created
        segmentId++
        segmentOutputSamples48k = 0
        lastCodecProgressNanos = nanoTime()
        currentSegment = Segment(segmentId, store.nextPacketSequence,
            created.preSkipSamples48k, created.outputChannels)
        synchronized(segmentRecords) { segmentRecords.add(checkNotNull(currentSegment)) }
    }

    private fun acceptPacket(bytes: ByteArray) {
        val duration = OpusPacket.samples(bytes)
        val result = store.append(bytes, duration, segmentId)
        if (result != OpusPacketBlockStore.AppendResult.ADDED) {
            pendingPacket = bytes
            throw StoreRefused(result)
        }
        lastCodecProgressNanos = nanoTime()
        segmentOutputSamples48k += duration
        val active = checkNotNull(codec)
        updateSegmentMetadata(active)
        queue.oldestSubmittedCaptureEndNanos()?.let { captured ->
            val latency = (nanoTime() - captured).coerceAtLeast(0)
            latestLatency = latency
            maximumLatency = maxOf(maximumLatency ?: 0, latency)
        }
        // The codec may still be reading the current slot after emitting an earlier packet.
        releaseConfirmedPcm()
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
        check(confirmed + 1 >= lastProcessedAudioEnd48k) { "Opus EOS omitted pending PCM" }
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

    private fun appendGap(samples48k: Long) {
        val result = store.appendGap(samples48k, OpusPacketBlockStore.GapReason.PACKET_REFUSED)
        if (result != OpusPacketBlockStore.AppendResult.ADDED) throw StoreRefused(result)
    }

    private fun checkIdle() {
        if (!queue.isEmpty() && nanoTime() - lastCodecProgressNanos >= codecIdleLimitNanos) {
            throw CodecDeadlineExceeded()
        }
    }

    override fun close() {
        stopRequested = true
        thread?.interrupt()
        queue.wake()
        // A failed or stuck codec never makes service teardown wait or erase recoverable PCM.
    }
}

internal class CodecDeadlineExceeded : IOException("Opus codec exceeded progress deadline")
