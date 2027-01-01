package cc.machado.audioblackbox.measurement

import android.content.Context
import cc.machado.audioblackbox.BuildConfig
import java.io.File

/** Bounded test-build diagnostic log. Call only from Android callbacks or the service thread. */
internal object AudioInputDiagnostics {
    private val lock = Any()
    private const val MAX_BYTES = 24 * 1024

    fun file(context: Context): File = File(context.filesDir, "audio_input.log")

    fun append(context: Context, detail: String) {
        if (!BuildConfig.IS_TEST_VERSION) return
        val safe = detail.replace('\n', ' ').replace('\r', ' ').take(500)
        synchronized(lock) {
            MemoryMeasurementLog.appendLine(file(context),
                "ABINPUT ${System.currentTimeMillis()} $safe\n", MAX_BYTES, preserveHeader = false)
        }
    }
}
