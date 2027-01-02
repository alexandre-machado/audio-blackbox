package cc.machado.audioblackbox.measurement

import android.content.Context
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.service.RecorderService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-lifetime owner: a long run continues if Settings is briefly left. */
object MemoryMeasurementController {
    data class State(val running: Boolean = false, val progress: String = "", val summary: String = "")
    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private val activityGenerationCounter = java.util.concurrent.atomic.AtomicLong(0L)
    val activityGeneration: Long get() = activityGenerationCounter.get()
    private var runner: MemoryMeasurementRunner? = null

    @Synchronized private fun getRunner(context: Context): MemoryMeasurementRunner =
        runner ?: MemoryMeasurementRunner(
            context.applicationContext.createConfigurationContext(context.resources.configuration),
        ).also { runner = it }

    fun snapshot(context: Context): MemoryMeasurementRunner.Snapshot = getRunner(context).snapshot(context)

    fun refresh(context: Context) {
        if (!BuildConfig.IS_TEST_VERSION) return
        val active = getRunner(context)
        mutableState.value = mutableState.value.copy(
            running = active.isRunning(), summary = active.lastSummary(),
        )
    }

    @Synchronized fun start(context: Context, longRun: Boolean): Boolean {
        if (!BuildConfig.IS_TEST_VERSION || mutableState.value.running ||
            RecorderService.captureState.value !is CaptureState.Recording) return false
        val active = getRunner(context)
        val previous = mutableState.value
        mutableState.value = State(running = true, progress = "…", summary = previous.summary)
        val started = active.start(longRun,
            progress = { message -> mutableState.value = mutableState.value.copy(progress = message) },
            done = { _ ->
                activityGenerationCounter.incrementAndGet()
                mutableState.value = State(summary = active.lastSummary())
            },
        )
        if (started) activityGenerationCounter.incrementAndGet()
        if (!started) refresh(context)
        return started
    }

    fun cancel() { runner?.cancel() }

    /** The manager must remeasure only after the worker has released its load. */
    fun cancelAndAwaitRelease(): Boolean = runner?.cancelAndAwaitRelease() ?: true
}
