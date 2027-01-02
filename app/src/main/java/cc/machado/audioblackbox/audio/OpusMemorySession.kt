package cc.machado.audioblackbox.audio

import cc.machado.audioblackbox.export.OpusMemorySave
import cc.machado.audioblackbox.export.OpusEncoding
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.util.concurrent.TimeUnit

internal const val OPUS_TRANSITION_RING_BYTES = 256 * 1024

/** Owns one codec worker and one packet store for a single capture format. */
internal class OpusMemorySession(
    @Volatile override var profile: MemoryFormatSwitchCoordinator.MemoryProfile,
    private val sink: StreamingExportSink,
    totalCeilingBytes: Long = OpusPacketBlockStore.DEFAULT_MAX_BYTES,
    private val automaticMemory: Boolean = false,
    codecFactory: (AudioConfig) -> OpusCodecSession = ::AndroidOpusCodecSession,
    workerNanoTime: () -> Long = android.os.SystemClock::elapsedRealtimeNanos,
) : MemoryFormatSwitchCoordinator.MemorySession {
    init { require(profile.format == SaveAudioFormat.OPUS) }
    /** Allocated during switch preparation; the engine drops its former PCM ring after turn. */
    val bridgeRing: RingBuffer by lazy {
        RingBuffer(OPUS_TRANSITION_RING_BYTES, initialConfig = profile.config)
    }
    private val savedThrough = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile var lastSwitchPrimingPacketsDropped: Long = 0L
        private set
    fun updateManualRetention(config: AudioConfig): Boolean {
        check(!automaticMemory && config.sampleRateHz == profile.config.sampleRateHz &&
            config.channelCount == profile.config.channelCount)
        val requested = manualTotalBudget(config)
        val adjusted = adjustTotalCeiling(requested, underPressure = false)
        if (adjusted.effectiveBytes + OpusPcmQueue.DEFAULT_CAPACITY_BYTES +
            OPUS_TRANSITION_RING_BYTES < requested) return false
        store.setRetentionSamples(config.bufferDurationMinutes * 60L * 48_000L)
        profile = profile.copy(config = config)
        return true
    }
    private fun retentionFloor(): Long = if (automaticMemory) 0L else store.retentionFloorSample48k
    val minimumAudibleSample48k: Long get() = maxOf(saveFloorSample48k,
        store.oldestAudibleSample48k, retentionFloor())
    fun liveStartFloor(): Long = maxOf(saveFloorSample48k,
        store.oldestAudibleSample48k, retentionFloor())
    val saveFloorSample48k: Long get() = savedThrough.get()
    fun markSavedThrough(sample48k: Long) {
        savedThrough.updateAndGet { old -> maxOf(old, sample48k) }
    }

    private val initialStoreMaxBytes: Long = (if (automaticMemory) {
        totalCeilingBytes.coerceIn(minimumAutomaticTotalBudget(profile.config),
            AUTOMATIC_MAX_TOTAL_BYTES)
    } else totalCeilingBytes) - OpusPcmQueue.DEFAULT_CAPACITY_BYTES - OPUS_TRANSITION_RING_BYTES

    val store = OpusPacketBlockStore(maxBytes = initialStoreMaxBytes,
        allowCeilingGrowth = true,
        initialRetentionSamples48k = if (automaticMemory) null else
            profile.config.bufferDurationMinutes * 60L * 48_000L,
        cutPreRollSamples48k = 3_840, nanoTime = workerNanoTime)
    val worker = OpusMemoryWorker(profile.config, store, codecFactory = codecFactory,
        nanoTime = workerNanoTime)
    override val retainedSamples48k: Long get() =
        (worker.captureEndSample48k - maxOf(store.oldestAudibleSample48k,
            saveFloorSample48k, retentionFloor()))
            .coerceAtLeast(0)

    /** UI duration comes from committed packet/gap timeline, never an assumed codec bitrate. */
    val bufferedDurationMillis: Long get() =
        (store.endSample48k - maxOf(store.oldestAudibleSample48k,
            minimumAudibleSample48k))
            .coerceAtLeast(0) / 48L
    val totalBudgetedBytes: Long get() = store.budgetedBytes +
        OpusPcmQueue.DEFAULT_CAPACITY_BYTES + OPUS_TRANSITION_RING_BYTES
    val currentTotalCeilingBytes: Long get() = store.ceilingBytes +
        OpusPcmQueue.DEFAULT_CAPACITY_BYTES + OPUS_TRANSITION_RING_BYTES
    val capacityMinutes: Int get() =
        estimatedCapacityMinutes(profile.config, currentTotalCeilingBytes)

    /** Service's automatic governor supplies a heap/system/Play ceiling in total bytes. */
    fun adjustTotalCeiling(requestedTotalBytes: Long, underPressure: Boolean):
        OpusPacketBlockStore.CeilingAdjustment {
        val bounded = if (automaticMemory) requestedTotalBytes.coerceIn(
            minimumAutomaticTotalBudget(profile.config), AUTOMATIC_MAX_TOTAL_BYTES)
        else requestedTotalBytes
        return store.adjustCeiling(bounded - OpusPcmQueue.DEFAULT_CAPACITY_BYTES -
            OPUS_TRANSITION_RING_BYTES,
            underPressure)
    }

    fun start() = worker.start()

    companion object {
        const val AUTOMATIC_MAX_TOTAL_BYTES = OpusPacketBlockStore.DEFAULT_MAX_BYTES

        private fun totalBudgetForMinutes(config: AudioConfig, minutes: Int): Long {
            require(minutes > 0)
            val bitrate = OpusEncoding.bitrate(config)
            val seconds = minutes * 60L
            val packets = seconds * 50L // The encoder emits 20 ms packets.
            val nominalPacketBytes = (bitrate + 399) / 400
            val nominalStoreBytes = OpusPacketBlockStore.nominalPacketBudget(
                packets, nominalPacketBytes)
            val encodedBytes = bitrate.toLong() * seconds / 8L
            // The nominal store count includes 56 bytes per packet and page-rounded blocks.
            // Add VBR headroom and the save reserve before accounting for PCM staging.
            return nominalStoreBytes + encodedBytes / 4L + 1024L * 1024L +
                OpusPcmQueue.DEFAULT_CAPACITY_BYTES + OPUS_TRANSITION_RING_BYTES
        }

        /** The manual window sizes memory from selected time and codec bitrate, with VBR headroom. */
        fun manualTotalBudget(config: AudioConfig): Long =
            totalBudgetForMinutes(config, config.bufferDurationMinutes)

        /** Mandatory five-minute floor for automatic Opus sessions, matching PCM's five-minute rule. */
        fun minimumAutomaticTotalBudget(config: AudioConfig): Long =
            totalBudgetForMinutes(config, AutomaticMemoryPolicy.MIN_MINUTES)

        /** Whole minutes fitting inside [totalCeilingBytes] under the conservative VBR budget. */
        fun estimatedCapacityMinutes(config: AudioConfig, totalCeilingBytes: Long): Int {
            if (totalCeilingBytes < totalBudgetForMinutes(config, 1)) return 0
            var low = 1
            var high = 120
            while (totalBudgetForMinutes(config, high) <= totalCeilingBytes && high < 10_000) {
                low = high
                high *= 2
            }
            while (low < high) {
                val mid = (low + high + 1) ushr 1
                if (totalBudgetForMinutes(config, mid) <= totalCeilingBytes) low = mid
                else high = mid - 1
            }
            return low
        }
    }

    /** Fix a regular Save at the encoded head once the worker is within one Opus packet. */
    fun saveCurrent(displayName: String, onBytesWritten: (Long) -> Unit = {}): OpusMemorySave.Result {
        val captureAtTap = if (worker.status.failure != null) store.endSample48k
            else worker.captureEndSample48k
        return OpusMemorySave(store, { worker.segments }, sink).save(displayName,
            sourceDrained = { false }, minimumAudibleSample48k = maxOf(saveFloorSample48k,
                store.oldestAudibleSample48k, retentionFloor()),
            onBytesWritten = onBytesWritten, onSavedAt = ::markSavedThrough) { copiedEnd ->
            if (copiedEnd >= captureAtTap - 1_920L) copiedEnd else null
        }
    }

    override fun offerFrame(pcm: ByteArray, offset: Int, length: Int,
        captureEndNanos: Long): MemoryFormatSwitchCoordinator.OfferResult {
        val result = worker.offerPcm(pcm, offset, length, captureEndNanos)
        return if (result == OpusPcmQueue.OfferResult.ADDED)
            MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED
        else MemoryFormatSwitchCoordinator.OfferResult.REFUSED
    }

    override fun offerGap(durationSamples48k: Long,
        reason: MemoryFormatSwitchCoordinator.GapReason): Boolean {
        val offered = worker.offerGap(durationSamples48k, when (reason) {
            MemoryFormatSwitchCoordinator.GapReason.MICROPHONE_RECREATED ->
                OpusPacketBlockStore.GapReason.MICROPHONE_RECREATED
            MemoryFormatSwitchCoordinator.GapReason.INTERRUPTION ->
                OpusPacketBlockStore.GapReason.INTERRUPTION
        })
        return offered
    }

    override fun sealAt(captureEndSample48k: Long): Boolean = try {
        if (worker.captureEndSample48k != captureEndSample48k) return false
        worker.requestFinish()
        true
    } catch (_: Throwable) { false }

    override fun saveCatchingUp(displayName: String, sourceDrained: () -> Boolean,
        freezeWhenCaughtUp: (Long) -> Long?): MemoryFormatSwitchCoordinator.SaveResult {
        return when (val result = OpusMemorySave(store, { worker.segments }, sink).save(
            displayName, sourceDrained, mustDrainToEos = true,
            freezeWhenCaughtUp = freezeWhenCaughtUp)) {
            is OpusMemorySave.Result.Saved -> {
                lastSwitchPrimingPacketsDropped = result.primingPacketsDropped
                MemoryFormatSwitchCoordinator.SaveResult.Saved
            }
            is OpusMemorySave.Result.Failed -> MemoryFormatSwitchCoordinator.SaveResult.Failed(
                when (result.reason) {
                    OpusMemorySave.FailureReason.STORAGE ->
                        MemoryFormatSwitchCoordinator.SaveFailure.STORAGE
                    OpusMemorySave.FailureReason.CLEANUP_FAILED ->
                        MemoryFormatSwitchCoordinator.SaveFailure.CLEANUP
                    OpusMemorySave.FailureReason.CATCH_UP_TIMEOUT ->
                        MemoryFormatSwitchCoordinator.SaveFailure.TIMEOUT
                    OpusMemorySave.FailureReason.SESSION_RESET ->
                        MemoryFormatSwitchCoordinator.SaveFailure.SESSION_RESET
                    OpusMemorySave.FailureReason.INVALID_PACKET,
                    OpusMemorySave.FailureReason.MISSING_SEGMENT ->
                        MemoryFormatSwitchCoordinator.SaveFailure.ENCODER
                    else -> MemoryFormatSwitchCoordinator.SaveFailure.OTHER
                })
        }
    }

    override fun isDrained(): Boolean = worker.status.finished
    override fun close() = worker.close()
    override fun discard(): Boolean = worker.discard(1, TimeUnit.SECONDS)
}
