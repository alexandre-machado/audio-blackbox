package cc.machado.audioblackbox.measurement

import android.content.Context
import cc.machado.audioblackbox.BuildConfig
import java.io.File
import java.io.FileOutputStream

/** Bounded private diagnostic log. Samples are synced so a process kill keeps prior minutes. */
internal object MemoryMeasurementLog {
    const val PREFIX = "ABMEM"
    private const val FILE_NAME = "memory_measurement.log"
    private const val MAX_BYTES = 64 * 1024
    private val lock = Any()

    fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    /** Start a long run with its own bounded log so its header survives all eight hours. */
    fun resetForLongRun(context: Context) {
        if (!BuildConfig.IS_TEST_VERSION) return
        synchronized(lock) {
            FileOutputStream(file(context), false).use { it.fd.sync() }
        }
    }

    fun append(context: Context, detail: String) {
        if (!BuildConfig.IS_TEST_VERSION) return
        val safe = detail.replace('\n', ' ').replace('\r', ' ').take(500)
        val line = "$PREFIX $safe\n"
        synchronized(lock) {
            val target = file(context)
            if (target.length() + line.toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
                val previous = target.takeIf(File::exists)?.readLines().orEmpty()
                val retained = previous.takeLast(250).joinToString("\n", postfix = "\n")
                    .toByteArray(Charsets.UTF_8).takeLast(MAX_BYTES / 2).toByteArray()
                FileOutputStream(target, false).use { it.write(retained); it.fd.sync() }
            }
            FileOutputStream(target, true).use {
                it.write(line.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
        }
    }
}
