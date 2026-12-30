package cc.machado.audioblackbox.measurement

import android.content.Context
import cc.machado.audioblackbox.BuildConfig
import java.io.File
import java.io.FileOutputStream

/** Two bounded private logs; each run is synced so process death retains its details. */
internal object MemoryMeasurementLog {
    const val PREFIX = "ABMEM"
    private const val SHORT_BYTES = 24 * 1024
    private const val LONG_BYTES = 40 * 1024
    private val lock = Any()
    private var activeLong = false

    fun file(context: Context): File = File(context.filesDir, "memory_measurement.log")
    fun longFile(context: Context): File = File(context.filesDir, "memory_measurement_long.log")

    fun beginRun(context: Context, longRun: Boolean) {
        if (!BuildConfig.IS_TEST_VERSION) return
        synchronized(lock) {
            activeLong = longRun
            val target = if (longRun) longFile(context) else file(context)
            FileOutputStream(target, false).use { it.fd.sync() }
        }
    }

    fun append(context: Context, detail: String) {
        if (!BuildConfig.IS_TEST_VERSION) return
        val safe = detail.replace('\n', ' ').replace('\r', ' ').take(500)
        val line = "$PREFIX $safe\n"
        synchronized(lock) {
            appendLine(if (activeLong) longFile(context) else file(context), line,
                if (activeLong) LONG_BYTES else SHORT_BYTES, preserveHeader = activeLong)
        }
    }

    internal fun appendLine(target: File, line: String, maxBytes: Int, preserveHeader: Boolean) {
        val bytes = line.toByteArray(Charsets.UTF_8)
        if (target.length() + bytes.size > maxBytes) {
            val previous = target.takeIf(File::exists)?.readLines().orEmpty()
            val header = if (preserveHeader) previous.take(8) else emptyList()
            val headBytes = (header.joinToString("\n", postfix = if (header.isEmpty()) "" else "\n"))
                .toByteArray(Charsets.UTF_8).size
            var remaining = maxBytes - headBytes - bytes.size
            val tail = ArrayList<String>()
            for (value in previous.drop(header.size).asReversed()) {
                val size = value.toByteArray(Charsets.UTF_8).size + 1
                if (remaining < size) break
                tail += value
                remaining -= size
            }
            val retained = (header + tail.asReversed()).joinToString("\n", postfix = "\n")
                .toByteArray(Charsets.UTF_8)
            FileOutputStream(target, false).use { it.write(retained); it.fd.sync() }
        }
        FileOutputStream(target, true).use { it.write(bytes); it.fd.sync() }
    }
}
