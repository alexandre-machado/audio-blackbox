package cc.machado.audioblackbox.audio

import android.content.Context
import android.media.AudioDeviceInfo
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Persists only Automatic (null) or a single usable AudioDeviceInfo type int. Never stores a
 * device name, Bluetooth address, or ephemeral port id. Disk writes run on [executor], never
 * on the main or capture thread.
 */
internal class AudioInputPreferenceStore(
    internal val file: File,
    private val executor: Executor,
    private val builtInMicType: Int = AudioDeviceInfo.TYPE_BUILTIN_MIC,
) {
    private val lock = Any()
    private var loaded = false
    private var current: Int? = null
    private var version = 0L
    private var writeScheduled = false

    fun loadSync(): Int? {
        synchronized(lock) {
            if (loaded || version > 0L) return current
        }
        val fromDisk = readFile()
        return synchronized(lock) {
            if (version == 0L) {
                current = fromDisk
                loaded = true
            }
            current
        }
    }

    fun load(onLoaded: (Int?) -> Unit) {
        executor.execute { onLoaded(loadSync()) }
    }

    fun save(type: Int?) {
        val valid = type?.takeIf { AudioInputRegistry.isUsableType(it, builtInMicType) }
        synchronized(lock) {
            current = valid
            loaded = true
            version++
            if (!writeScheduled) {
                writeScheduled = true
                executor.execute(::flush)
            }
        }
    }

    private fun flush() {
        while (true) {
            val (snapshot, writingVersion) = synchronized(lock) { current to version }
            runCatching { writeFile(snapshot) }
            synchronized(lock) {
                if (version == writingVersion) {
                    writeScheduled = false
                    return
                }
            }
        }
    }

    private fun readFile(): Int? {
        if (!file.isFile || file.length() > 64) return null
        val text = runCatching { file.readText(Charsets.UTF_8).trim() }.getOrNull() ?: return null
        if (text.isEmpty() || text == AUTOMATIC_TOKEN) return null
        val parsed = text.toIntOrNull() ?: return null
        return parsed.takeIf { AudioInputRegistry.isUsableType(it, builtInMicType) }
    }

    private fun writeFile(value: Int?) {
        file.parentFile?.mkdirs()
        val temporary = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(temporary).use { stream ->
            val writer = stream.writer(Charsets.UTF_8)
            writer.write(value?.toString() ?: AUTOMATIC_TOKEN)
            writer.write("\n")
            writer.flush()
            stream.fd.sync()
        }
        try {
            Files.move(temporary.toPath(), file.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val AUTOMATIC_TOKEN = "auto"
        private val io = Executors.newSingleThreadExecutor { task ->
            Thread(task, "audio-input-preference").apply { isDaemon = true }
        }

        fun forContext(context: Context): AudioInputPreferenceStore = AudioInputPreferenceStore(
            File(context.noBackupFilesDir, "audio_input_preference.txt"), io)
    }
}
