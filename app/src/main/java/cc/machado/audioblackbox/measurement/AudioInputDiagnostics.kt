package cc.machado.audioblackbox.measurement

import android.content.Context
import cc.machado.audioblackbox.BuildConfig
import android.util.Log
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Nonblocking producer with a bounded queue and a single ordered writer. */
internal class AudioInputEventQueue(
    private val executor: Executor,
    private val write: (String) -> Unit,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var pending = 0
    private var lastInputsAt = Long.MIN_VALUE
    private var suppressed = 0

    fun offer(detail: String) {
        val now = nowMillis()
        val safe = detail.replace('\n', ' ').replace('\r', ' ').take(500)
        synchronized(lock) {
            if (safe.startsWith("inputs=") && lastInputsAt != Long.MIN_VALUE &&
                now - lastInputsAt < 250L) {
                suppressed = (suppressed + 1).coerceAtMost(Int.MAX_VALUE)
                return
            }
            if (pending >= 64) {
                suppressed = (suppressed + 1).coerceAtMost(Int.MAX_VALUE)
                return
            }
            if (safe.startsWith("inputs=")) lastInputsAt = now
            val line = "ABINPUT $now $safe" +
                (if (suppressed > 0) " suppressed=$suppressed" else "") + "\n"
            suppressed = 0
            pending++
            executor.execute {
                try { write(line) } finally { synchronized(lock) { pending-- } }
            }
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
