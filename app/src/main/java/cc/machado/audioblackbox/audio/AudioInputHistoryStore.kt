package cc.machado.audioblackbox.audio

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Only input type, energy and end time are durable. Two headsets of the same type deliberately
 * share one latest average: neither a Bluetooth address/name nor an ephemeral port id is saved.
 * All file reads and writes run on [executor], never on the main or capture thread.
 */
internal class AudioInputHistoryStore(
    internal val file: File,
    private val executor: Executor,
) {
    private val lock = Any()
    private val latest = HashMap<Int, AudioInputEnergy>()
    private var version = 0L
    private var writeScheduled = false

    fun load(onLoaded: (Map<Int, AudioInputEnergy>) -> Unit) {
        executor.execute {
            val fromDisk = readFile()
            val snapshot = synchronized(lock) {
                for ((type, energy) in fromDisk) {
                    // An in-process collection wins even if the wall clock moved backwards.
                    latest.putIfAbsent(type, energy)
                }
                latest.toMap()
            }
            onLoaded(snapshot)
        }
    }

    fun save(type: Int, energy: AudioInputEnergy) {
        if (!AudioInputRegistry.isExternalType(type) && type != android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC)
            return
        if (energy.sampleCount <= 0 || !energy.sumSquares.isFinite() || energy.sumSquares < 0.0 ||
            energy.collectedAtMillis < 0) return
        synchronized(lock) {
            // Calls arrive in collection order; wall-clock timestamps are display data, not
            // ordering keys. A user can move the clock backwards while recording.
            latest[type] = energy
            version++
            if (!writeScheduled) {
                writeScheduled = true
                executor.execute(::flush)
            }
        }
    }

    private fun flush() {
        while (true) {
            val (snapshot, writingVersion) = synchronized(lock) { latest.toMap() to version }
            runCatching { writeFile(snapshot) }
            synchronized(lock) {
                if (version == writingVersion) {
                    writeScheduled = false
                    return
                }
            }
        }
    }

    private fun readFile(): Map<Int, AudioInputEnergy> {
        if (!file.isFile || file.length() > 4096) return emptyMap()
        return runCatching {
            file.readLines().mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size != 4) return@mapNotNull null
                val type = parts[0].toIntOrNull() ?: return@mapNotNull null
                val sum = parts[1].toDoubleOrNull() ?: return@mapNotNull null
                val count = parts[2].toLongOrNull() ?: return@mapNotNull null
                val at = parts[3].toLongOrNull() ?: return@mapNotNull null
                if ((!AudioInputRegistry.isExternalType(type) &&
                        type != android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC) ||
                    !sum.isFinite() || sum < 0.0 || count <= 0 || at < 0) return@mapNotNull null
                type to AudioInputEnergy(sum, count, at)
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun writeFile(values: Map<Int, AudioInputEnergy>) {
        file.parentFile?.mkdirs()
        val temporary = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(temporary).use { stream ->
            val writer = stream.writer(Charsets.UTF_8)
            values.toSortedMap().forEach { (type, energy) ->
                writer.write("$type\t${energy.sumSquares}\t${energy.sampleCount}\t${energy.collectedAtMillis}\n")
            }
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
        private val io = Executors.newSingleThreadExecutor { task ->
            Thread(task, "audio-input-history").apply { isDaemon = true }
        }

        fun forContext(context: Context): AudioInputHistoryStore = AudioInputHistoryStore(
            File(context.noBackupFilesDir, "audio_input_history.tsv"), io)
    }
}
