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

    @Synchronized fun start(longRun: Boolean, progress: (String) -> Unit, done: (String) -> Unit): Boolean {
        if (!BuildConfig.IS_TEST_VERSION || worker?.isAlive == true) return false
        cancelled.set(false)
        loggedLines = 0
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
                        runCatching { MemoryMeasurementLog.append(context, "capture transition=$current") }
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
        lines += "Capture at start: ${captureAtStart.javaClass.simpleName}"
        val before = footprint()
        lines += "RSS anonymous+swap before=${footprintText(before)}"
        val noGc = mutableListOf<Long>()
        val withGc = mutableListOf<Long>()
        var invalidTrials = 0
        repeat(6) { repetition ->
            if (cancelled.get() || SystemClock.elapsedRealtime() - started >= MemoryMeasurementPolicy.SHORT_LIMIT_MS) return@repeat
            val chunks = ArrayList<ByteArray>()
            val initialSystem = memoryInfo()
            val target = minOf(maxChunks, MemoryMeasurementPolicy.additionalChunks(
                runtime.maxMemory(), usedHeap(), initialSystem.availMem, initialSystem.threshold,
            ))
            val baseline = settledFootprint()
            var peak = baseline
            val random = Random(SystemClock.elapsedRealtimeNanos() xor repetition.toLong())
            try {
                for (i in 0 until target) {
                    val system = memoryInfo()
                    if (cancelled.get() || SystemClock.elapsedRealtime() - started >= MemoryMeasurementPolicy.SHORT_LIMIT_MS ||
                        MemoryMeasurementPolicy.systemPressure(system.availMem, system.threshold, system.lowMemory) ||
                        usedHeap() + MemoryMeasurementPolicy.CHUNK_BYTES + 2L * MemoryMeasurementPolicy.CHUNK_BYTES >=
                        runtime.maxMemory() * 85 / 100) break
                    chunks.add(MemoryMeasurementLoad.filledChunk(random))
                    if (i % 4 == 0 || i == target - 1) {
                        footprint()?.let { peak = maxOf(peak ?: it, it) }
                        progress(context.getString(R.string.memory_progress_short, repetition + 1, i, target))
                    }
                }
                footprint()?.let { peak = maxOf(peak ?: it, it) }
                val allocatedBytes = chunks.size.toLong() * MemoryMeasurementPolicy.CHUNK_BYTES
                val validity = MemoryMeasurementPolicy.loadValidity(allocatedBytes, baseline, peak)
                val risePercent = MemoryMeasurementPolicy.risePercent(allocatedBytes, baseline, peak)
                lines += "Run ${repetition + 1}: allocated=${chunks.size} MiB; RSS baseline=${footprintText(baseline)} peak=${footprintText(peak)} rise=${risePercent?.let { "$it%" } ?: "unavailable"}; load=$validity"
                if (validity != MemoryMeasurementPolicy.LoadValidity.VALID) invalidTrials++
                logNew(lines)
            } catch (oom: OutOfMemoryError) {
                lines += "Run ${repetition + 1}: allocation OOM at ${chunks.size} MiB"
                invalidTrials++
                logNew(lines)
            } finally {
                val released = chunks.size
                val allocatedBytes = released.toLong() * MemoryMeasurementPolicy.CHUNK_BYTES
                val validity = MemoryMeasurementPolicy.loadValidity(allocatedBytes, baseline, peak)
                chunks.clear()
                val requestGc = repetition % 2 == 1
                val releaseAt = SystemClock.elapsedRealtime()
                if (requestGc) System.gc()
                val targetFootprint = if (validity == MemoryMeasurementPolicy.LoadValidity.VALID)
                    baseline!! + (peak!! - baseline) / 10 else null
                var returnedMs: Long? = null
                var unavailable = false
                while (targetFootprint != null && !cancelled.get() && SystemClock.elapsedRealtime() - releaseAt < 15_000) {
                    val current = footprint()
                    if (current == null) { unavailable = true; break }
                    if (current <= targetFootprint) { returnedMs = SystemClock.elapsedRealtime() - releaseAt; break }
                    Thread.sleep(MemoryMeasurementPolicy.RETURN_POLL_MS)
                }
                val returnText = when {
                    validity != MemoryMeasurementPolicy.LoadValidity.VALID -> "not measurable (load $validity)"
                    unavailable -> "not measurable (RSS unavailable)"
                    cancelled.get() -> "cancelled"
                    returnedMs != null -> "$returnedMs ms"
                    else -> ">15 s (not returned within deadline)"
                }
                lines += "Run ${repetition + 1}: released=$released MiB; GC requested=$requestGc; return to 10% above baseline=$returnText (10 ms polling)"
                if (validity == MemoryMeasurementPolicy.LoadValidity.VALID && !unavailable && !cancelled.get()) {
                    val measuredOrBound = returnedMs ?: 15_001L
                    if (requestGc) withGc += measuredOrBound else noGc += measuredOrBound
                }
                logNew(lines)
                // Reset only after the no-GC observation window has closed. Otherwise the
                // previous trial's unreclaimed chunks would shrink the next trial's load.
                if (!requestGc) System.gc()
            }
        }
        lines += "Return without GC: median=${noGc.medianText()} worst=${noGc.maxOrNull().latencyText()}; valid trials=${noGc.size}"
        lines += "Return with GC: median=${withGc.medianText()} worst=${withGc.maxOrNull().latencyText()}; valid trials=${withGc.size}"
        lines += "Invalid load trials=$invalidTrials; any invalid trial invalidates the short-run comparison."
        lines += "RSS anonymous+swap after=${footprintText(footprint())}"
        lines += "Capture at end: ${RecorderService.captureState.value}"
        val gaps = gapProbe.result()
        lines += if (gaps.measured) "Audio gaps estimate=${gaps.estimatedMissingMs} ms; longest write stall=${gaps.longestStallMs} ms"
            else "Audio gaps: not measured (recording inactive or cursor unavailable)"
        if (!cancelled.get() && includeOpus) benchmarkOpus(lines, progress, started)
        if (cancelled.get()) lines += "Cancelled"
        val environment = if (Build.FINGERPRINT.contains("generic", true) || Build.MODEL.contains("emulator", true)) "emulator" else "physical device"
        lines += "Short duration=${SystemClock.elapsedRealtime() - started} ms; environment=$environment."
        if (cancelled.get()) saveSummary(context.getString(R.string.memory_cancelled_summary))
        else if (invalidTrials > 0 || noGc.isEmpty() || withGc.isEmpty())
            saveSummary(context.getString(R.string.memory_invalid_summary))
        else saveSummary(context.getString(R.string.memory_short_summary,
            noGc.medianText(), withGc.medianText(),
            if (gaps.measured) context.getString(R.string.memory_audio_gap_summary,
                gaps.estimatedMissingMs, gaps.longestStallMs)
            else context.getString(R.string.memory_audio_not_measured)))
        logNew(lines)
    }

    private fun runLong(lines: MutableList<String>, progress: (String) -> Unit) {
        val start = SystemClock.elapsedRealtime()
        val chunks = ArrayList<ByteArray>()
        val initialSystem = memoryInfo()
        val target = minOf(maxChunks, MemoryMeasurementPolicy.additionalChunks(
            runtime.maxMemory(), usedHeap(), initialSystem.availMem, initialSystem.threshold))
        val initialCapture = RecorderService.captureState.value
        val baseline = settledFootprint()
        var peak = baseline
        val random = Random(SystemClock.elapsedRealtimeNanos())
        var stopReason: String? = null
        try {
            for (i in 0 until target) {
                stopReason = longStopReason(start)
                if (stopReason != null) break
                chunks.add(MemoryMeasurementLoad.filledChunk(random))
                if (i % 4 == 0 || i == target - 1) footprint()?.let { peak = maxOf(peak ?: it, it) }
                if (i % 4 == 0) progress(context.getString(R.string.memory_progress_long_load, i, target))
            }
            footprint()?.let { peak = maxOf(peak ?: it, it) }
            val allocatedBytes = chunks.size.toLong() * MemoryMeasurementPolicy.CHUNK_BYTES
            val validity = MemoryMeasurementPolicy.loadValidity(allocatedBytes, baseline, peak)
            lines += "Long load=${chunks.size} MiB; RSS baseline=${footprintText(baseline)} peak=${footprintText(peak)} rise=${MemoryMeasurementPolicy.risePercent(allocatedBytes, baseline, peak)?.let { "$it%" } ?: "unavailable"}; load=$validity; capture at start=$initialCapture"
            logNew(lines)
            if (validity != MemoryMeasurementPolicy.LoadValidity.VALID) {
                lines += "Long result INVALID: physical RSS did not rise by at least 90% of allocation, or RSS was unavailable."
                saveSummary(context.getString(R.string.memory_invalid_summary))
                logNew(lines)
                return
            }
            var minute = 0
            var nextSampleAt = SystemClock.elapsedRealtime()
            while (true) {
                stopReason = longStopReason(start)
                if (stopReason != null) break
                if (SystemClock.elapsedRealtime() < nextSampleAt) {
                    Thread.sleep(100)
                    continue
                }
                val system = memoryInfo()
                val state = RecorderService.captureState.value
                val elapsedMs = SystemClock.elapsedRealtime() - start
                lines += "minute=$minute elapsed=$elapsedMs ms RSS anonymous+swap=${footprintText(footprint())} RAM available=${mib(system.availMem)} MiB battery=${batteryPercent()}% capture=$state"
                logNew(lines)
                val summary = context.getString(R.string.memory_long_summary, minute, footprintText(footprint()), batteryPercent())
                progress(summary)
                saveSummary(summary)
                minute++
                nextSampleAt = SystemClock.elapsedRealtime() + 60_000
            }
            lines += "Stopped: reason=$stopReason battery=${batteryPercent()}% elapsed=${SystemClock.elapsedRealtime() - start} ms"
            saveSummary(context.getString(R.string.memory_long_stopped_summary))
            logNew(lines)
        } finally { chunks.clear(); System.gc() }
    }

    private fun longStopReason(startMs: Long): String? {
        if (cancelled.get()) return "cancelled"
        if (RecorderService.captureState.value !is CaptureState.Recording) return "capture stopped"
        val system = memoryInfo()
        if (MemoryMeasurementPolicy.systemPressure(system.availMem, system.threshold, system.lowMemory))
            return "system low memory or less than 64 MiB above threshold"
        if (usedHeap() + 2L * MemoryMeasurementPolicy.CHUNK_BYTES >= runtime.maxMemory() * 85 / 100)
            return "app heap headroom exhausted"
        if (batteryPercent() < 20) return "battery below 20%"
        if (SystemClock.elapsedRealtime() - startMs >= MemoryMeasurementPolicy.LONG_LIMIT_MS)
            return "eight-hour limit"
        return null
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
                    else -> localized("other", "outro", displayContext)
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
