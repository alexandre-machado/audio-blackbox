package cc.machado.audioblackbox.audio

import cc.machado.audioblackbox.export.ForwardRecordingEngine
import cc.machado.audioblackbox.export.ForwardRecordingFailureReason
import cc.machado.audioblackbox.export.ForwardRecordingState
import cc.machado.audioblackbox.export.OpusMemorySave
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.export.StreamingOpusWriter
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.io.IOException
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Streams retained and future Opus packets into one OGG live file. */
internal class OpusForwardRecordingEngine(
    private val session: OpusMemorySession,
    private val sink: StreamingExportSink,
    private val monotonicNanos: () -> Long = System::nanoTime,
    private val entitlement: () -> cc.machado.audioblackbox.billing.Entitlement =
        { cc.machado.audioblackbox.billing.Entitlement.Unknown },
    private val freeCapMillis: Long = cc.machado.audioblackbox.export.liveRecordingCapMillis(),
    private val captureState: () -> CaptureState = { CaptureState.Recording },
    private val onSaveResult: (OpusMemorySave.Result) -> Unit = {},
) {
    private val lock = Any()
    private val _state = MutableStateFlow<ForwardRecordingState>(ForwardRecordingState.Idle)
    val state: StateFlow<ForwardRecordingState> = _state.asStateFlow()
    fun acknowledgeTerminalState(expected: ForwardRecordingState) {
        synchronized(lock) {
            if (_state.value == expected &&
                (expected is ForwardRecordingState.Success || expected is ForwardRecordingState.Error))
                _state.value = ForwardRecordingState.Idle
        }
    }
    private val stopAtSample48k = AtomicLong(-1)
    private val stopDeadlineNanos = AtomicLong(Long.MAX_VALUE)
    private val freeLimitReached = AtomicBoolean(false)
    private var thread: Thread? = null

    fun start(customDisplayName: String? = null): ForwardRecordingState {
        val ready = CountDownLatch(1)
        val timedOut = AtomicBoolean(false)
        synchronized(lock) {
            if (thread != null) return ForwardRecordingState.Error(
                ForwardRecordingFailureReason.FORWARD_RECORDING_ALREADY_IN_PROGRESS,
                "Forward recording is already in progress")
            stopAtSample48k.set(-1)
            stopDeadlineNanos.set(Long.MAX_VALUE)
            freeLimitReached.set(false)
            val startedAtNanos = monotonicNanos()
            val name = customDisplayName ?: ForwardRecordingEngine.generateDisplayName(
                Date(), StreamingOpusWriter.FILE_EXTENSION)
            thread = Thread({
                try {
                    val generation = session.store.sessionGeneration
                    if (session.store.nextPacketSequence == 0L &&
                        !session.store.awaitSequence(generation, 0, 5_000))
                        throw IOException("No encoded audio available for live recording")
                    var bytesWritten = 0L
                    val result = OpusMemorySave(session.store, { session.worker.segments }, sink)
                        .save(name, sourceDrained = { false }, followUntilStopped = true,
                            minimumAudibleSample48k = session.liveStartFloor(),
                            onSavedAt = session::markSavedThrough,
                            onPrepared = {
                                if (timedOut.get()) throw IOException("Opus live preparation timed out")
                                _state.value = ForwardRecordingState.Recording(name, 0L,
                                    freeRemainingMillis = if (entitlement() ==
                                        cc.machado.audioblackbox.billing.Entitlement.Free)
                                        freeCapMillis else null,
                                    format = SaveAudioFormat.OPUS)
                                ready.countDown()
                            }, onBytesWritten = { bytes ->
                                bytesWritten = bytes
                                val current = _state.value
                                if (current is ForwardRecordingState.Recording)
                                    _state.value = current.copy(bytesWritten = bytes)
                            }) { copiedEnd ->
                            if (session.worker.status.failure != null)
                                throw IOException("Opus memory worker failed during live recording")
                            val remaining = if (entitlement() ==
                                cc.machado.audioblackbox.billing.Entitlement.Free)
                                freeCapMillis - (monotonicNanos() - startedAtNanos) / 1_000_000L
                            else null
                            val recording = _state.value as? ForwardRecordingState.Recording
                            if (recording != null) _state.value = recording.copy(
                                freeRemainingMillis = remaining?.coerceAtLeast(0L)?.let {
                                    ((it + 999L) / 1000L) * 1000L })
                            if (remaining != null && remaining <= 0L &&
                                stopAtSample48k.compareAndSet(-1, stopTargetSample48k())) {
                                freeLimitReached.set(true)
                                stopDeadlineNanos.set(monotonicNanos() + TimeUnit.SECONDS.toNanos(30))
                            }
                            val target = stopAtSample48k.get()
                            if (target < 0) null
                            else if (copiedEnd >= target) copiedEnd
                            else {
                                if (monotonicNanos() >= stopDeadlineNanos.get())
                                    throw IOException("Opus live recording could not catch up")
                                null
                            }
                        }
                    onSaveResult(result)
                    _state.value = when (result) {
                        is OpusMemorySave.Result.Saved -> ForwardRecordingState.Success(name,
                            bytesWritten, freeLimitReached.get())
                        is OpusMemorySave.Result.Failed -> ForwardRecordingState.Error(
                            if (result.reason == OpusMemorySave.FailureReason.CLEANUP_FAILED)
                                ForwardRecordingFailureReason.PARTIAL_FILE
                            else ForwardRecordingFailureReason.WRITE_FAILED,
                            "Opus live recording failed: ${result.reason}")
                    }
                } catch (failure: Throwable) {
                    _state.value = ForwardRecordingState.Error(
                        ForwardRecordingFailureReason.UNEXPECTED_FAILURE,
                        failure.message ?: "Opus live recording failed", failure)
                } finally {
                    ready.countDown()
                    synchronized(lock) { thread = null }
                }
            }, "Opus-live-recording").apply { isDaemon = true; start() }
        }
        if (!ready.await(10, TimeUnit.SECONDS)) {
            timedOut.set(true)
            stopAtSample48k.compareAndSet(-1, stopTargetSample48k())
            session.store.wakeReaders()
            return ForwardRecordingState.Error(ForwardRecordingFailureReason.SINK_OPEN_FAILED,
                "Opus live recording did not open in time").also { _state.value = it }
        }
        return _state.value
    }

    fun stop(): ForwardRecordingState {
        val running = synchronized(lock) { thread } ?: return _state.value
        stopAtSample48k.compareAndSet(-1, stopTargetSample48k())
        stopDeadlineNanos.set(monotonicNanos() + TimeUnit.SECONDS.toNanos(30))
        session.store.wakeReaders()
        running.join()
        return _state.value
    }

    val isActive: Boolean get() = synchronized(lock) { thread != null }
    fun blocksCaptureFormatChange(current: AudioConfig, next: AudioConfig): Boolean = isActive &&
        (current.sampleRateHz != next.sampleRateHz || current.channelCount != next.channelCount)

    companion object {
        fun canStartAnother(current: OpusForwardRecordingEngine?): Boolean = current?.isActive != true
    }

    private fun stopTargetSample48k(): Long = (session.worker.captureEndSample48k -
        if (captureState() !is CaptureState.Recording) 1_920L else 0L).coerceAtLeast(0L)
}
