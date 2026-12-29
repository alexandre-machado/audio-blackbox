package cc.machado.audioblackbox.measurement

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.export.OpusEncoding
import cc.machado.audioblackbox.export.StreamingOpusWriter
import cc.machado.audioblackbox.service.RecorderService
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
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
    private var worker: Thread? = null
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

    fun snapshot(): Snapshot {
        val system = memoryInfo()
        return Snapshot(
            heapMaxMiB = mib(runtime.maxMemory()),
            memoryClassMiB = activityManager.memoryClass,
            largeMemoryClassMiB = activityManager.largeMemoryClass,
            usedHeapMiB = mib(usedHeap()),
            totalRamMiB = mib(system.totalMem),
            availableRamMiB = mib(system.availMem),
            lowThresholdMiB = mib(system.threshold),
            lastExit = previousExit(),
        )
    }

    fun previousExit(): String = lastExit()
    fun lastSummary(): String = context.getSharedPreferences("memory_measurement", Context.MODE_PRIVATE)
        .getString("last_summary", "") ?: ""
    fun isRunning(): Boolean = worker?.isAlive == true

    fun cancel() { cancelled.set(true); worker?.interrupt() }

    fun start(longRun: Boolean, progress: (String) -> Unit, done: (String) -> Unit) {
        check(BuildConfig.IS_TEST_VERSION) { "Memory measurement is test-version only" }
        check(worker?.isAlive != true)
        cancelled.set(false)
        loggedLines = 0
        worker = Thread({
            val lines = mutableListOf<String>()
            val captureFaults = AtomicInteger(0)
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
            try {
                lines += "Audio Blackbox internal memory measurement; test version only"
                lines += "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}); model ${Build.MODEL}"
                lines += "Heap max=${mib(runtime.maxMemory())} MiB; memoryClass=${activityManager.memoryClass} MiB; largeMemoryClass=${activityManager.largeMemoryClass} MiB"
                val memory = memoryInfo()
                lines += "System total=${mib(memory.totalMem)} MiB; available=${mib(memory.availMem)} MiB; low threshold=${mib(memory.threshold)} MiB"
                lines += "Last exit: ${previousExit()}"
                lines += "Execution in app process with capture; no separate process (separate heap would falsify pressure on capture)."
                logNew(lines)
                if (longRun) runLong(lines, progress) else runShort(lines, progress, captureFaults)
            } catch (e: InterruptedException) {
                lines += "Cancelled"
            } catch (e: OutOfMemoryError) {
                lines += "Allocation failed: OutOfMemoryError"
            } catch (e: Exception) {
                lines += "Measurement failed: ${e.javaClass.simpleName}: ${e.message}"
            } finally {
                monitor.cancel()
                lines += "Capture non-recording transitions=${captureFaults.get()}"
                logNew(lines)
                context.getSharedPreferences("memory_measurement", Context.MODE_PRIVATE).edit()
                    .putString("last_summary", lines.takeLast(3).joinToString("\n").take(800)).apply()
                done(lines.joinToString("\n"))
            }
        }, "memory-measurement").also { it.start() }
    }

    private fun runShort(lines: MutableList<String>, progress: (String) -> Unit, captureFaults: AtomicInteger) {
        val started = SystemClock.elapsedRealtime()
        val captureAtStart = RecorderService.captureState.value
        lines += "Capture at start: ${captureAtStart.javaClass.simpleName}"
        val before = footprint()
        lines += "RSS anonymous+swap before=${mib(before)} MiB"
        val observations = mutableListOf<String>()
        val noGc = mutableListOf<Long>()
        val withGc = mutableListOf<Long>()
        repeat(6) { repetition ->
            if (cancelled.get() || SystemClock.elapsedRealtime() - started >= MemoryMeasurementPolicy.SHORT_LIMIT_MS) return@repeat
            val chunks = ArrayList<ByteArray>()
            val target = minOf(maxChunks, MemoryMeasurementPolicy.additionalChunks(
                runtime.maxMemory(), usedHeap(), memoryInfo().availMem,
            ))
            val baseline = footprint()
            var peak = baseline
            try {
                for (i in 0 until target) {
                    if (cancelled.get() || SystemClock.elapsedRealtime() - started >= MemoryMeasurementPolicy.SHORT_LIMIT_MS ||
                        memoryInfo().availMem <= memoryInfo().threshold + 2L * MemoryMeasurementPolicy.CHUNK_BYTES) break
                    chunks.add(ByteArray(MemoryMeasurementPolicy.CHUNK_BYTES).also { it[0] = 1; it[it.lastIndex] = 1 })
                    if (i % 4 == 0) {
                        peak = maxOf(peak, footprint())
                        progress("${repetition + 1}/6: $i/$target MiB; capture ${RecorderService.captureState.value.javaClass.simpleName}")
                    }
                    if (RecorderService.captureState.value !is CaptureState.Recording && captureAtStart is CaptureState.Recording) {
                        observations += "capture changed at allocation $i to ${RecorderService.captureState.value}"
                    }
                }
                peak = maxOf(peak, footprint())
                lines += "Run ${repetition + 1}: allocated=${chunks.size} MiB; RSS anonymous+swap peak=${mib(peak)} MiB"
                logNew(lines)
            } catch (oom: OutOfMemoryError) {
                lines += "Run ${repetition + 1}: allocation OOM at ${chunks.size} MiB"
                logNew(lines)
            } finally {
                val released = chunks.size
                chunks.clear()
                val requestGc = repetition % 2 == 1
                val releaseAt = SystemClock.elapsedRealtime()
                if (requestGc) System.gc()
                val targetFootprint = baseline + (peak - baseline) / 10
                var returnedMs: Long? = null
                while (!cancelled.get() && SystemClock.elapsedRealtime() - releaseAt < 15_000) {
                    if (footprint() <= targetFootprint) { returnedMs = SystemClock.elapsedRealtime() - releaseAt; break }
                    Thread.sleep(250)
                }
                lines += "Run ${repetition + 1}: released=$released MiB; GC requested=$requestGc; return to 10% above baseline=${returnedMs?.let { "$it ms" } ?: ">15 s"}"
                val measuredOrBound = returnedMs ?: 15_001L
                if (requestGc) withGc += measuredOrBound else noGc += measuredOrBound
                logNew(lines)
                // Reset only after the no-GC observation window has closed. Otherwise the
                // previous trial's unreclaimed chunks would shrink the next trial's load.
                if (!requestGc) System.gc()
            }
        }
        lines += "Return without GC: median=${noGc.medianText()} worst=${noGc.maxOrNull().latencyText()}"
        lines += "Return with GC: median=${withGc.medianText()} worst=${withGc.maxOrNull().latencyText()}"
        lines += "RSS anonymous+swap after=${mib(footprint())} MiB"
        lines += "Capture at end: ${RecorderService.captureState.value}; observed interruptions=${captureFaults.get()}"
        lines += observations
        if (captureAtStart !is CaptureState.Recording) lines += "Capture fault check unavailable: recording was not active at start."
        if (!cancelled.get() && includeOpus) benchmarkOpus(lines, progress, started)
        if (cancelled.get()) lines += "Cancelled"
        val environment = if (Build.FINGERPRINT.contains("generic", true) || Build.MODEL.contains("emulator", true)) "emulator" else "physical device"
        lines += "Short duration=${SystemClock.elapsedRealtime() - started} ms; environment=$environment."
        logNew(lines)
    }

    private fun runLong(lines: MutableList<String>, progress: (String) -> Unit) {
        val start = SystemClock.elapsedRealtime()
        val chunks = ArrayList<ByteArray>()
        val target = minOf(maxChunks, MemoryMeasurementPolicy.additionalChunks(runtime.maxMemory(), usedHeap(), memoryInfo().availMem))
        val initialCapture = RecorderService.captureState.value
        logNew(lines)
        try {
            for (i in 0 until target) {
                if (cancelled.get() || batteryPercent() < 20 ||
                    memoryInfo().availMem <= memoryInfo().threshold + 2L * MemoryMeasurementPolicy.CHUNK_BYTES) break
                chunks.add(ByteArray(MemoryMeasurementPolicy.CHUNK_BYTES).also { it[0] = 1 })
                if (i % 4 == 0) progress("Long: $i/$target MiB")
            }
            lines += "Long load=${chunks.size} MiB; capture at start=$initialCapture"
            logNew(lines)
            var minute = 0
            while (!MemoryMeasurementPolicy.shouldStop(SystemClock.elapsedRealtime() - start,
                    MemoryMeasurementPolicy.LONG_LIMIT_MS, batteryPercent(), cancelled.get())) {
                val system = memoryInfo()
                val state = RecorderService.captureState.value
                lines += "minute=$minute RSS anonymous+swap=${mib(footprint())} MiB RAM available=${mib(system.availMem)} MiB battery=${batteryPercent()}% capture=$state"
                logNew(lines)
                progress("Long: minute $minute; battery ${batteryPercent()}%; capture $state")
                minute++
                Thread.sleep(60_000)
            }
            lines += "Stopped: cancelled=${cancelled.get()} battery=${batteryPercent()}% elapsed=${SystemClock.elapsedRealtime() - start} ms"
            logNew(lines)
        } finally { chunks.clear(); System.gc() }
    }

    private fun benchmarkOpus(lines: MutableList<String>, progress: (String) -> Unit, started: Long) {
        // Use the production writer and resampler. /dev/null discards synthetic output without
        // storing audio. Process CPU includes the app's work, not the remote codec service.
        for (preset in QualityPreset.entries) {
            if (cancelled.get() || SystemClock.elapsedRealtime() - started >= MemoryMeasurementPolicy.SHORT_LIMIT_MS) break
            progress("Opus ${preset.name}")
            val config = preset.config(5)
            if (!OpusEncoding.available(config)) { lines += "Opus ${preset.name}: unavailable"; continue }
            try {
                val cpuStart = Process.getElapsedCpuTime()
                var complete = true
                FileOutputStream("/dev/null").use { sink ->
                    StreamingOpusWriter(sink.fd, config).use { writer ->
                        val pcm = ByteArray(4096) { index -> ((index * 37 + index / 7) and 0xff).toByte() }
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
                val cpuMsPerMinute = Process.getElapsedCpuTime() - cpuStart
                lines += "Opus ${preset.name}: process CPU=$cpuMsPerMinute ms per minute audio (60 s synthetic PCM; production writer/resampler; codec service excluded; capture may contribute); completed=$complete"
                logNew(lines)
            } catch (e: Exception) {
                lines += "Opus ${preset.name}: ${e.javaClass.simpleName}"
                logNew(lines)
            }
        }
    }

    private fun usedHeap() = runtime.totalMemory() - runtime.freeMemory()
    private fun memoryInfo() = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
    private fun footprint(): Long = runCatching {
        File("/proc/self/status").useLines { lines ->
            val values = lines.filter { it.startsWith("RssAnon:") || it.startsWith("VmSwap:") }
                .map { it.substringAfter(':').trim().substringBefore(' ').toLong() * 1024L }.toList()
            values.sum()
        }
    }.getOrDefault(-1L)
    private fun batteryPercent(): Int {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 0
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) level * 100 / scale else 0
    }
    private fun lastExit(): String = if (Build.VERSION.SDK_INT >= 30) {
        activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
            ?.let {
                val reason = when (it.reason) {
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
                    ApplicationExitInfo.REASON_CRASH -> "crash"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
                    ApplicationExitInfo.REASON_ANR -> "app not responding"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "user requested"
                    ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped"
                    else -> "other"
                }
                "reason=$reason (${it.reason}) timestamp=${it.timestamp}"
            } ?: "unavailable"
    } else "unavailable below API 30"
    private fun logNew(lines: List<String>) {
        while (loggedLines < lines.size) {
            runCatching { MemoryMeasurementLog.append(context, lines[loggedLines]) }
            loggedLines++
        }
        context.getSharedPreferences("memory_measurement", Context.MODE_PRIVATE).edit()
            .putString("last_summary", lines.takeLast(3).joinToString("\n").take(800)).commit()
    }
    private fun mib(bytes: Long) = (bytes.toDouble() / MemoryMeasurementPolicy.CHUNK_BYTES).roundToLong()
    private fun Long?.latencyText(): String = when {
        this == null -> "n/a"
        this > 15_000 -> ">15 s"
        else -> "$this ms"
    }
    private fun List<Long>.medianText() = MemoryMeasurementPolicy.median(this).latencyText()
}
