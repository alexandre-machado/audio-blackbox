package cc.machado.audioblackbox.measurement

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.export.OpusEncoding
import cc.machado.audioblackbox.export.StreamingOpusWriter
import cc.machado.audioblackbox.service.RecorderService
import cc.machado.audioblackbox.service.diagnosticCaptureState
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Test-version only. Uses the same process as capture, but never touches its buffer or hot thread. */
class MemoryMeasurementRunner(
    context: Context,
    maxChunks: Int = Int.MAX_VALUE,
    includeOpus: Boolean = true,
) {
    private val context: Context = context
    private val maxChunks: Int = maxChunks
    private val includeOpus: Boolean = includeOpus
    private val cancelled = AtomicBoolean(false)
    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private val runtime = Runtime.getRuntime()
    @Volatile private var worker: Thread? = null
    private var loggedLines = 0

    data class Snapshot(
        val heapMaxMiB: Long,
        val memoryClassMiB: Int,
        val largeMemoryClassMiB: Int,
        val usedHeapMiB: Long,
        val totalRamMiB: Long,
        val availableRamMiB: Long,
        val lowThresholdMiB: Long,
        val lastExit: String,
    )

    fun snapshot(displayContext: Context = context): Snapshot {
        val system = memoryInfo()
        return Snapshot(
            heapMaxMiB = mib(runtime.maxMemory()),
            memoryClassMiB = activityManager.memoryClass,
            largeMemoryClassMiB = activityManager.largeMemoryClass,
            usedHeapMiB = mib(usedHeap()),
            totalRamMiB = mib(system.totalMem),
            availableRamMiB = mib(system.availMem),
            lowThresholdMiB = mib(system.threshold),
            lastExit = previousExit(displayContext),
        )
    }

    fun previousExit(displayContext: Context = context): String = lastExit(displayContext)
    fun lastSummary(): String = context.getSharedPreferences("memory_measurement", Context.MODE_PRIVATE)
        .getString("last_summary", "") ?: ""
    fun isRunning(): Boolean = worker?.isAlive == true

    fun cancel() { cancelled.set(true); worker?.interrupt() }

    /** Waits off the capture thread until the worker has released every temporary load. */
    fun cancelAndAwaitRelease(timeoutMillis: Long = 5_000L): Boolean {
        val active = worker ?: return true
        cancel()
        if (active === Thread.currentThread()) return false
        return try {
            active.join(timeoutMillis)
            !active.isAlive
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    @Synchronized fun start(longRun: Boolean, progress: (String) -> Unit, done: (String) -> Unit): Boolean {
        if (!BuildConfig.IS_TEST_VERSION || worker?.isAlive == true) return false
        cancelled.set(false)
        loggedLines = 0
        runCatching { MemoryMeasurementLog.beginRun(context, longRun) }.getOrElse {
            saveSummary("Memory measurement log unavailable: ${it.javaClass.simpleName}")
            return false
        }
        worker = Thread({
            val lines = mutableListOf<String>()
            val captureFaults = AtomicInteger(0)
            val gapProbe = CaptureGapProbe()
            val monitor = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            monitor.launch {
                var previous = RecorderService.captureState.value
                RecorderService.captureState.collect { current ->
                    if (current != previous && current !is CaptureState.Recording) {
                        captureFaults.incrementAndGet()
                        runCatching {
                            MemoryMeasurementLog.append(context,
                                "capture transition=${diagnosticCaptureState(current)}")
                        }
                    }
                    previous = current
                }
            }
            monitor.launch {
                while (isActive) {
                    val state = RecorderService.captureState.value
                    gapProbe.sample(
                        recording = state is CaptureState.Recording,
                        cursor = RecorderService.engine.writeCursor(),
                        timeMs = SystemClock.elapsedRealtime(),
                        bytesPerSecond = RecorderService.captureConfig.bytesPerSecond,
                    )
                    delay(MemoryMeasurementPolicy.CAPTURE_POLL_MS)
                }
            }
            try {
                lines += "Audio Blackbox internal memory measurement; test version only"
                lines += "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}); model ${Build.MODEL}"
                lines += "Heap max=${mib(runtime.maxMemory())} MiB; memoryClass=${activityManager.memoryClass} MiB; largeMemoryClass=${activityManager.largeMemoryClass} MiB"
                val memory = memoryInfo()
                lines += "System total=${mib(memory.totalMem)} MiB; available=${mib(memory.availMem)} MiB; low threshold=${mib(memory.threshold)} MiB"
                lines += "Last exit: ${previousExit()}"
                lines += "Execution in app process with capture; no separate process (separate heap would falsify pressure on capture)."
                logNew(lines)
                if (longRun) runLong(lines, progress) else runShort(lines, progress, gapProbe)
            } catch (e: InterruptedException) {
                lines += "Cancelled"
                saveSummary(context.getString(R.string.memory_cancelled_summary))
            } catch (e: OutOfMemoryError) {
                lines += "Allocation failed: OutOfMemoryError"
                saveSummary(context.getString(R.string.memory_failed_summary))
            } catch (e: Exception) {
                lines += "Measurement failed: ${e.javaClass.simpleName}: ${e.message}"
                saveSummary(context.getString(R.string.memory_failed_summary))
            } finally {
                monitor.cancel()
                lines += "Capture non-recording transitions=${captureFaults.get()}"
                val gaps = gapProbe.result()
                lines += if (gaps.measured) {
                    "Audio gaps estimate=${gaps.estimatedMissingMs} ms; maximum cursor lag=${gaps.maximumLagMs} ms; longest write stall=${gaps.longestStallMs} ms; read/state errors=${captureFaults.get()}"
                } else "Audio gaps: not measured (recording inactive or cursor unavailable)"
                logNew(lines)
                done(lines.joinToString("\n"))
            }
        }, "memory-measurement").also { it.start() }
        return true
    }

    private fun runShort(lines: MutableList<String>, progress: (String) -> Unit, gapProbe: CaptureGapProbe) {
        val started = SystemClock.elapsedRealtime()
        val captureAtStart = RecorderService.captureState.value
        lines += "Capture at start: ${diagnosticCaptureState(captureAtStart)}"
        val before = settledFootprint()
        val captureGrowth = captureGrowth()
        lines += "RSS anonymous+swap before=${footprintText(before)}"
        val noGc = mutableListOf<Long>()
        val withGc = mutableListOf<Long>()
        var invalidAttempts = 0
        var noSafeRoom = false
        repeat(6) { repetition ->
            if (noSafeRoom || cancelled.get() || SystemClock.elapsedRealtime() - started >= MemoryMeasurementPolicy.SHORT_LIMIT_MS) return@repeat
            for (attempt in 1..(MemoryMeasurementPolicy.MAX_LOAD_RETRIES + 1)) {
                if (cancelled.get() || SystemClock.elapsedRealtime() - started >= MemoryMeasurementPolicy.SHORT_LIMIT_MS) break
                val result = shortAttempt(lines, progress, started, before, captureGrowth, repetition, attempt)
                if (result.noSafeRoom) { noSafeRoom = true; break }
                if (result.latencyMs != null) {
                    if (repetition % 2 == 1) withGc += result.latencyMs else noGc += result.latencyMs
                    break
                }
                invalidAttempts++
                if (cancelled.get()) break
            }
        }
        lines += "Return without GC: median=${noGc.medianText()} worst=${noGc.maxOrNull().latencyText()}; valid trials=${noGc.size}/3"
        lines += "Return with GC: median=${withGc.medianText()} worst=${withGc.maxOrNull().latencyText()}; valid trials=${withGc.size}/3"
        lines += "Invalid attempts=$invalidAttempts; up to two retries per trial."
        lines += "RSS anonymous+swap after=${footprintText(footprint())}"
        lines += "Capture at end: ${diagnosticCaptureState(RecorderService.captureState.value)}"
        val gaps = gapProbe.result()
        lines += if (gaps.measured) "Audio gaps estimate=${gaps.estimatedMissingMs} ms; longest write stall=${gaps.longestStallMs} ms"
            else "Audio gaps: not measured (recording inactive or cursor unavailable)"
        if (!cancelled.get() && includeOpus) benchmarkOpus(lines, progress, started)
        if (cancelled.get()) lines += "Cancelled"
        val environment = if (Build.FINGERPRINT.contains("generic", true) || Build.MODEL.contains("emulator", true)) "emulator" else "physical device"
        lines += "Short duration=${SystemClock.elapsedRealtime() - started} ms; environment=$environment."
        if (cancelled.get()) saveSummary(context.getString(R.string.memory_cancelled_summary))
        else if (!MemoryMeasurementPolicy.hasEnoughValidTrials(noGc.size, withGc.size))
            saveSummary(if (noSafeRoom) context.getString(R.string.memory_no_safe_room)
                else context.getString(R.string.memory_insufficient_valid_summary, noGc.size, withGc.size))
        else {
            val summary = context.getString(R.string.memory_short_summary,
                "${noGc.medianText()} (${context.getString(R.string.memory_valid_count, noGc.size)})",
                "${withGc.medianText()} (${context.getString(R.string.memory_valid_count, withGc.size)})",
                if (gaps.measured) context.getString(R.string.memory_audio_gap_summary,
                    gaps.estimatedMissingMs, gaps.longestStallMs)
                else context.getString(R.string.memory_audio_not_measured))
            val counted = "$summary ${context.getString(R.string.memory_total_valid_count, noGc.size + withGc.size)}"
            saveSummary(if (noSafeRoom) "$counted ${context.getString(R.string.memory_no_safe_room)}"
                else counted)
        }
        logNew(lines)
    }

    private data class ShortAttempt(val latencyMs: Long?, val noSafeRoom: Boolean = false)

    private fun shortAttempt(lines: MutableList<String>, progress: (String) -> Unit,
                             started: Long, reference: Long?, captureGrowth: CaptureMemoryGrowth,
                             repetition: Int, attempt: Int): ShortAttempt {
        val label = "Run ${repetition + 1} attempt $attempt"
        val baseline = waitForBaseline(reference, captureGrowth)
        if (baseline == null) {
            lines += "$label: baseline did not return near initial RSS plus capture growth within 20 s, or RSS unavailable"
            logNew(lines)
            return ShortAttempt(null)
        }
        val attemptGrowth = captureGrowth()
        val systemAtStart = memoryInfo()
        val target = minOf(maxChunks, MemoryMeasurementPolicy.additionalChunks(
            runtime.maxMemory(), usedHeap(), systemAtStart.availMem, systemAtStart.threshold))
        if (target == 0) {
            lines += "$label: no safe room to load"
            logNew(lines)
            return ShortAttempt(null, noSafeRoom = true)
        }
        val chunks = ArrayList<ByteArray>()
        val random = Random(SystemClock.elapsedRealtimeNanos() xor repetition.toLong() xor attempt.toLong())
        var peak: Long? = baseline
        var validity = MemoryMeasurementPolicy.LoadValidity.UNAVAILABLE
        var allocationFailed = false
        try {
            for (i in 0 until target) {
                val system = memoryInfo()
                if (cancelled.get() || SystemClock.elapsedRealtime() - started >= MemoryMeasurementPolicy.SHORT_LIMIT_MS ||
                    MemoryMeasurementPolicy.systemPressure(system.availMem, system.threshold, system.lowMemory) ||
                    MemoryMeasurementPolicy.heapStop(usedHeap() + MemoryMeasurementPolicy.CHUNK_BYTES, runtime.maxMemory())) break
                chunks.add(MemoryMeasurementLoad.filledChunk(random))
                if (i % 4 == 0 || i == target - 1) {
                    footprint()?.let { peak = maxOf(peak ?: it, it) }
                    progress(context.getString(R.string.memory_progress_short, repetition + 1, i, target))
                }
            }
            footprint()?.let { peak = maxOf(peak ?: it, it) }
            val allocated = chunks.size.toLong() * MemoryMeasurementPolicy.CHUNK_BYTES
            validity = MemoryMeasurementPolicy.loadValidity(allocated, baseline, peak)
            lines += "$label: allocated=${chunks.size} MiB; RSS baseline=${footprintText(baseline)} peak=${footprintText(peak)} rise=${MemoryMeasurementPolicy.risePercent(allocated, baseline, peak)?.let { "$it%" } ?: "unavailable"}; load=$validity"
            logNew(lines)
        } catch (_: OutOfMemoryError) {
            allocationFailed = true
            lines += "$label: allocation OOM at ${chunks.size} MiB"
            logNew(lines)
        } finally {
            chunks.clear()
        }
        val requestGc = repetition % 2 == 1
        val releaseAt = SystemClock.elapsedRealtime()
        if (requestGc) System.gc()
        val measurable = !allocationFailed && validity == MemoryMeasurementPolicy.LoadValidity.VALID
        var returnedMs: Long? = null
        var unavailable = false
        while (measurable && !cancelled.get() && SystemClock.elapsedRealtime() - releaseAt < 15_000) {
            val current = footprint()
            if (current == null) { unavailable = true; break }
            val targetFootprint = attemptGrowth.returnTarget(baseline, peak!!, RecorderService.engine.writeCursor())
            if (current <= targetFootprint) { returnedMs = SystemClock.elapsedRealtime() - releaseAt; break }
            Thread.sleep(MemoryMeasurementPolicy.RETURN_POLL_MS)
        }
        lines += "$label: GC requested=$requestGc; return to baseline plus capture growth and 10% of load=" + when {
            !measurable -> "not measurable (load $validity)"
            unavailable -> "not measurable (RSS unavailable)"
            cancelled.get() -> "cancelled"
            returnedMs != null -> "$returnedMs ms"
            else -> ">15 s (not returned within deadline)"
        }
        logNew(lines)
        // Reset after observation, including failed loads, before the next baseline wait.
        if (!requestGc) System.gc()
        return if (measurable && !unavailable && !cancelled.get())
            ShortAttempt(returnedMs ?: 15_001L) else ShortAttempt(null)
    }

    private fun runLong(lines: MutableList<String>, progress: (String) -> Unit) {
        val start = SystemClock.elapsedRealtime()
        val initialCapture = RecorderService.captureState.value
        val reference = settledFootprint()
        val captureGrowth = captureGrowth()
        val guard = MemoryMeasurementLongGuard(
            startMs = start,
            nowMs = SystemClock::elapsedRealtime,
            sample = {
                val system = memoryInfo()
                MemoryMeasurementLongGuard.Sample(
                    recording = RecorderService.captureState.value is CaptureState.Recording,
                    systemAvailable = system.availMem,
                    systemThreshold = system.threshold,
                    systemLow = system.lowMemory,
                    heapUsed = usedHeap(), heapMax = runtime.maxMemory(),
                    batteryPercent = batteryPercent(),
                )
            },
            reclaim = System::gc,
        )
        var stopReason: String? = null
        var heldChunks: ArrayList<ByteArray>? = null
        var noSafeRoom = false
        try {
            for (attempt in 1..(MemoryMeasurementPolicy.MAX_LOAD_RETRIES + 1)) {
                val baseline = waitForBaseline(reference, captureGrowth)
                if (baseline == null) {
                    lines += "Long attempt $attempt: baseline did not return near initial RSS plus capture growth within 20 s, or RSS unavailable"
                    logNew(lines)
                    continue
                }
                val system = memoryInfo()
                val target = minOf(maxChunks, MemoryMeasurementPolicy.additionalChunks(
                    runtime.maxMemory(), usedHeap(), system.availMem, system.threshold,
                    MemoryMeasurementPolicy.LONG_FILL_PERCENT))
                if (target == 0) {
                    lines += "Long attempt $attempt: no safe room to load"
                    noSafeRoom = true
                    logNew(lines)
                    break
                }
                val candidate = ArrayList<ByteArray>()
                var peak: Long? = baseline
                val random = Random(SystemClock.elapsedRealtimeNanos() xor attempt.toLong())
                try {
                    for (i in 0 until target) {
                        stopReason = guard.stopReason(cancelled.get())
                        if (stopReason != null) break
                        candidate.add(MemoryMeasurementLoad.filledChunk(random))
                        if (i % 4 == 0 || i == target - 1) footprint()?.let { peak = maxOf(peak ?: it, it) }
                        if (i % 4 == 0) progress(context.getString(R.string.memory_progress_long_load, i, target))
                    }
                    footprint()?.let { peak = maxOf(peak ?: it, it) }
                    val allocated = candidate.size.toLong() * MemoryMeasurementPolicy.CHUNK_BYTES
                    val validity = MemoryMeasurementPolicy.loadValidity(allocated, baseline, peak)
                    lines += "Long attempt $attempt: allocated=${candidate.size} MiB; RSS baseline=${footprintText(baseline)} peak=${footprintText(peak)} rise=${MemoryMeasurementPolicy.risePercent(allocated, baseline, peak)?.let { "$it%" } ?: "unavailable"}; load=$validity; capture at start=${diagnosticCaptureState(initialCapture)}"
                    logNew(lines)
                    if (stopReason == null && validity == MemoryMeasurementPolicy.LoadValidity.VALID) {
                        heldChunks = candidate
                        break
                    }
                } catch (_: OutOfMemoryError) {
                    lines += "Long attempt $attempt: allocation OOM at ${candidate.size} MiB"
                    logNew(lines)
                }
                candidate.clear()
                System.gc()
                if (stopReason != null) break
            }
            if (heldChunks == null) {
                lines += if (stopReason != null) "Stopped during load: reason=$stopReason"
                    else if (noSafeRoom) "Long result: no safe room to load"
                    else "Long result INVALID: no verified physical load after three attempts"
                saveSummary(context.getString(if (noSafeRoom) R.string.memory_no_safe_room
                    else if (stopReason != null) R.string.memory_long_stopped_summary
                    else R.string.memory_invalid_summary))
                logNew(lines)
                return
            }
            var nextSampleAt = SystemClock.elapsedRealtime()
            while (true) {
                stopReason = guard.stopReason(cancelled.get())
                if (stopReason != null) break
                if (SystemClock.elapsedRealtime() < nextSampleAt) {
                    Thread.sleep(MemoryMeasurementPolicy.LONG_CHECK_MS)
                    continue
                }
                val system = memoryInfo()
                val state = RecorderService.captureState.value
                val elapsedMs = SystemClock.elapsedRealtime() - start
                val minute = elapsedMs / 60_000
                lines += "minute=$minute elapsed=$elapsedMs ms RSS anonymous+swap=${footprintText(footprint())} RAM available=${mib(system.availMem)} MiB battery=${batteryPercent()}% capture=${diagnosticCaptureState(state)}"
                logNew(lines)
                val summary = context.getString(R.string.memory_long_summary, minute.toInt(), footprintText(footprint()), batteryPercent())
                progress(summary)
                saveSummary(summary)
                nextSampleAt = SystemClock.elapsedRealtime() + MemoryMeasurementPolicy.LONG_LOG_MS
            }
            lines += "Stopped: reason=$stopReason battery=${batteryPercent()}% elapsed=${SystemClock.elapsedRealtime() - start} ms"
            saveSummary(context.getString(R.string.memory_long_stopped_summary))
            logNew(lines)
        } finally { heldChunks?.clear(); System.gc() }
    }

    private fun benchmarkOpus(lines: MutableList<String>, progress: (String) -> Unit, started: Long) {
        // Measure only this worker thread. The matching PCM copy control captures loop overhead;
        // remote codec-service CPU is outside this process and is excluded.
        for (preset in QualityPreset.entries) {
            if (cancelled.get() || SystemClock.elapsedRealtime() - started >= MemoryMeasurementPolicy.SHORT_LIMIT_MS) break
            progress("Opus ${preset.name}")
            val config = preset.config(5)
            if (!OpusEncoding.available(config)) { lines += "Opus ${preset.name}: unavailable"; continue }
            try {
                val pcm = ByteArray(4096) { index -> ((index * 37 + index / 7) and 0xff).toByte() }
                val copy = ByteArray(pcm.size)
                var controlRemaining = config.bytesPerSecond * 60
                val controlWallStart = SystemClock.elapsedRealtimeNanos()
                val controlCpuStart = Debug.threadCpuTimeNanos()
                while (controlRemaining > 0 && !cancelled.get() &&
                    SystemClock.elapsedRealtime() - started < MemoryMeasurementPolicy.SHORT_LIMIT_MS) {
                    val count = minOf(pcm.size, controlRemaining)
                    System.arraycopy(pcm, 0, copy, 0, count)
                    controlRemaining -= count
                }
                val controlCpuMs = (Debug.threadCpuTimeNanos() - controlCpuStart) / 1_000_000
                val controlWallMs = (SystemClock.elapsedRealtimeNanos() - controlWallStart) / 1_000_000
                if (controlRemaining != 0) { lines += "Opus ${preset.name}: control incomplete"; continue }
                val encodeWallStart = SystemClock.elapsedRealtimeNanos()
                val encodeCpuStart = Debug.threadCpuTimeNanos()
                var complete = true
                FileOutputStream("/dev/null").use { sink ->
                    StreamingOpusWriter(sink.fd, config).use { writer ->
                        var remaining = config.bytesPerSecond * 60
                        while (remaining > 0 && !cancelled.get() &&
                            SystemClock.elapsedRealtime() - started < MemoryMeasurementPolicy.SHORT_LIMIT_MS) {
                            val count = minOf(pcm.size, remaining)
                            writer.write(pcm, 0, count)
                            remaining -= count
                        }
                        complete = remaining == 0
                        if (complete) writer.finish()
                    }
                }
                val encodeCpuMs = (Debug.threadCpuTimeNanos() - encodeCpuStart) / 1_000_000
                val encodeWallMs = (SystemClock.elapsedRealtimeNanos() - encodeWallStart) / 1_000_000
                lines += "Opus ${preset.name}: worker-thread CPU=${encodeCpuMs} ms; control copy CPU=$controlCpuMs ms; incremental CPU=${(encodeCpuMs - controlCpuMs).coerceAtLeast(0)} ms per 60 s audio; encode wall=$encodeWallMs ms; control wall=$controlWallMs ms; production writer/resampler; remote codec-service CPU excluded; completed=$complete"
                logNew(lines)
            } catch (e: Exception) {
                lines += "Opus ${preset.name}: ${e.javaClass.simpleName}"
                logNew(lines)
            }
        }
    }

    private fun usedHeap() = runtime.totalMemory() - runtime.freeMemory()
    private fun memoryInfo() = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
    private fun footprint(): Long? = runCatching {
        File("/proc/self/status").useLines { lines ->
            val values = lines.filter { it.startsWith("RssAnon:") || it.startsWith("VmSwap:") }
                .map { it.substringAfter(':').trim().substringBefore(' ').toLong() * 1024L }.toList()
            if (values.size == 2) values.sum() else null
        }
    }.getOrNull()
    private fun footprintText(bytes: Long?): String = bytes?.let { "${mib(it)} MiB" } ?: "unavailable"
    private fun captureGrowth(): CaptureMemoryGrowth = if (RecorderService.captureState.value is CaptureState.Recording)
        CaptureMemoryGrowth(RecorderService.engine.writeCursor(), RecorderService.engine.capacityBytes())
    else CaptureMemoryGrowth(null, null)

    private fun waitForBaseline(reference: Long?, captureGrowth: CaptureMemoryGrowth): Long? {
        if (reference == null) return null
        System.gc()
        val started = SystemClock.elapsedRealtime()
        var previous: Long? = null
        var stableReadings = 0
        while (!cancelled.get() && SystemClock.elapsedRealtime() - started < MemoryMeasurementPolicy.BASELINE_WAIT_MS) {
            val current = footprint() ?: return null
            val adjustedReference = reference + captureGrowth.bytesAt(RecorderService.engine.writeCursor())
            stableReadings = if (MemoryMeasurementPolicy.nearBaseline(adjustedReference, current) &&
                previous != null && kotlin.math.abs(current - previous) <= MemoryMeasurementPolicy.CHUNK_BYTES)
                stableReadings + 1 else 0
            if (stableReadings >= 2) return current
            previous = current
            Thread.sleep(MemoryMeasurementPolicy.BASELINE_POLL_MS)
        }
        return null
    }
    private fun settledFootprint(): Long? {
        var previous = footprint() ?: return null
        repeat(20) {
            Thread.sleep(50)
            val current = footprint() ?: return null
            if (kotlin.math.abs(current - previous) <= MemoryMeasurementPolicy.CHUNK_BYTES) return current
            previous = current
        }
        return null
    }
    private fun batteryPercent(): Int {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 0
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) level * 100 / scale else 0
    }
    private fun lastExit(displayContext: Context): String = if (Build.VERSION.SDK_INT >= 30) {
        activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
            ?.let {
                val reason = when (it.reason) {
                    ApplicationExitInfo.REASON_LOW_MEMORY -> localized("low memory", "pouca memória", displayContext)
                    ApplicationExitInfo.REASON_CRASH -> localized("crash", "falha do app", displayContext)
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> localized("native crash", "falha nativa", displayContext)
                    ApplicationExitInfo.REASON_ANR -> localized("app not responding", "app sem resposta", displayContext)
                    ApplicationExitInfo.REASON_USER_REQUESTED -> localized("user requested", "pedido do usuário", displayContext)
                    ApplicationExitInfo.REASON_USER_STOPPED -> localized("user stopped", "parado pelo usuário", displayContext)
                    else -> MemoryExitReasonLabel.label(it.reason,
                        displayContext.resources.configuration.locales[0].language == "pt")
                        ?: localized("other", "outro", displayContext)
                }
                val whenText = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(it.timestamp))
                "${localized("Reason", "Motivo", displayContext)}: $reason (${it.reason}) · $whenText"
            } ?: localized("unavailable", "indisponível", displayContext)
    } else localized("unavailable below Android 11", "indisponível antes do Android 11", displayContext)
    private fun localized(en: String, pt: String, displayContext: Context = context): String =
        if (displayContext.resources.configuration.locales[0].language == "pt") pt else en
    private fun logNew(lines: List<String>) {
        while (loggedLines < lines.size) {
            runCatching { MemoryMeasurementLog.append(context, lines[loggedLines]) }
            loggedLines++
        }
    }
    private fun saveSummary(value: String) {
        context.getSharedPreferences("memory_measurement", Context.MODE_PRIVATE).edit()
            .putString("last_summary", value.take(800)).commit()
    }
    private fun mib(bytes: Long) = (bytes.toDouble() / MemoryMeasurementPolicy.CHUNK_BYTES).roundToLong()
    private fun Long?.latencyText(): String = when {
        this == null -> "n/a"
        this > 15_000 -> ">15 s"
        else -> "$this ms"
    }
    private fun List<Long>.medianText() = MemoryMeasurementPolicy.median(this).latencyText()
}
