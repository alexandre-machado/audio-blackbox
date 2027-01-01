package cc.machado.audioblackbox.measurement

import android.content.Context
import cc.machado.audioblackbox.BuildConfig
import android.util.Log
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Nonblocking producer with a bounded queue and a single ordered writer. */
internal class AudioInputEventQueue(
    private val executor: Executor,
    private val write: (String) -> Unit,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val throttleMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val schedule: (Long, () -> Unit) -> Unit = { delay, action ->
        timer.schedule(action, delay, TimeUnit.MILLISECONDS)
    },
) {
    private val lock = Any()
    private val pending = ArrayDeque<String>()
    private var draining = false
    private var lastInputsAt = Long.MIN_VALUE
    private var suppressed = 0
    private var coalescedInput: String? = null
    private var scheduled = false
    private var scheduleVersion = 0L

    private fun enqueue(line: String) {
        if (pending.size == 64) pending.removeFirst()
        pending.addLast(line)
        if (!draining) {
            draining = true
            executor.execute(::drain)
        }
    }

    private fun drain() {
        while (true) {
            val line = synchronized(lock) {
                if (pending.isEmpty()) {
                    draining = false
                    return
                }
                pending.removeFirst()
            }
            runCatching { write(line) }
        }
    }

    private fun flushCoalesced(expectedVersion: Long? = null) = synchronized(lock) {
        if (expectedVersion != null && expectedVersion != scheduleVersion) return@synchronized
        scheduled = false
        val line = coalescedInput ?: return@synchronized
        scheduleVersion++
        coalescedInput = null
        lastInputsAt = throttleMillis()
        enqueue(line + " suppressed=$suppressed\n")
        suppressed = 0
    }

    fun offer(detail: String) {
        val now = nowMillis()
        val tick = throttleMillis()
        val safe = detail.replace('\n', ' ').replace('\r', ' ').take(500)
        synchronized(lock) {
            val input = safe.startsWith("inputs=")
            val elapsed = tick - lastInputsAt
            if (input && lastInputsAt != Long.MIN_VALUE && elapsed >= 0L &&
                elapsed < 250L) {
                coalescedInput = "ABINPUT $now $safe"
                suppressed = (suppressed + 1).coerceAtMost(Int.MAX_VALUE)
                if (!scheduled) {
                    scheduled = true
                    val version = ++scheduleVersion
                    schedule(250L - elapsed) { flushCoalesced(version) }
                }
                return
            }
            if (coalescedInput != null) flushCoalesced()
            if (input) lastInputsAt = tick
            val line = "ABINPUT $now $safe" +
                (if (suppressed > 0) " suppressed=$suppressed" else "") + "\n"
            suppressed = 0
            enqueue(line)
        }
    }

    private companion object {
        val timer = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "audio-input-log-timer").apply { isDaemon = true }
        }
    }
}

/** Bounded test-build diagnostic log. The callback never touches the file system. */
internal object AudioInputDiagnostics {
    private const val MAX_BYTES = 24 * 1024
    private val io = Executors.newSingleThreadExecutor { task ->
        Thread(task, "audio-input-diagnostics").apply { isDaemon = true }
    }
    private val queue = AudioInputEventQueue(io, { line ->
        Log.i("AudioInputMonitor", line.trimEnd())
        runCatching {
            val context = appContext ?: return@runCatching
            MemoryMeasurementLog.appendLine(file(context), line, MAX_BYTES, preserveHeader = false)
        }.onFailure { Log.w("AudioInputMonitor", "Could not append audio input diagnostic", it) }
    })
    @Volatile private var appContext: Context? = null

    fun file(context: Context): File = File(context.filesDir, "audio_input.log")

    fun append(context: Context, detail: String) {
        if (!BuildConfig.IS_TEST_VERSION) return
        appContext = context.applicationContext
        queue.offer(detail)
    }
}
