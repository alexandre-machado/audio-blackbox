package cc.machado.audioblackbox.audio

import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioInputHistoryStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private class QueuedExecutor : Executor {
        val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { tasks.addLast(command) }
        fun drain() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
    }

    @Test fun completionIsWrittenOffCallerAndSurvivesAStoreAndPortReplacement() {
        val io = QueuedExecutor()
        val file = File(temp.newFolder("no_backup"), "audio_input_history.tsv")
        val store = AudioInputHistoryStore(file, io)
        val first = AudioInputEnergy(32768.0, 2, 101L)
        val latest = AudioInputEnergy(8192.0, 4, 202L)
        store.save(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, first)
        store.save(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, latest)
        assertFalse("no synchronous write on the callback thread", file.exists())
        assertEquals("rapid completions coalesce to one write", 1, io.tasks.size)
        io.drain()
        val bytes = file.readText()
        assertFalse(bytes.contains("headset"))
        assertFalse(bytes.contains("address"))
        assertFalse(bytes.contains("port"))
        assertEquals("7\t8192.0\t4\t202\n", bytes)

        var restored = emptyMap<Int, AudioInputEnergy>()
        AudioInputHistoryStore(file, io).load { restored = it }
        assertTrue(restored.isEmpty())
        io.drain()
        assertEquals(latest, restored[android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO])
        val registry = AudioInputRegistry(android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC)
        registry.restoreHistory(restored)
        registry.updateDevices(listOf(AudioInputDescriptor(99,
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO)))
        assertEquals(latest, registry.state.value.devices.single().previousEnergy)
    }

    @Test fun invalidOrUnusableStoredRowsAreDiscarded() {
        val io = QueuedExecutor()
        val file = File(temp.newFolder("no_backup"), "audio_input_history.tsv")
        file.writeText("18\t100.0\t2\t1\n7\tNaN\t2\t2\n7\t8.0\t4\t3\n")
        var restored = emptyMap<Int, AudioInputEnergy>()
        AudioInputHistoryStore(file, io).load { restored = it }
        io.drain()
        assertEquals(mapOf(7 to AudioInputEnergy(8.0, 4, 3)), restored)
    }

    @Test fun laterCollectionWinsEvenWhenWallClockMovesBackward() {
        val io = QueuedExecutor()
        val file = File(temp.newFolder("rollback"), "audio_input_history.tsv")
        val store = AudioInputHistoryStore(file, io)
        val first = AudioInputEnergy(100.0, 2, 10_000L)
        val later = AudioInputEnergy(0.0, 4, 50L)
        store.save(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, first)
        io.drain()
        store.save(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, later)
        io.drain()
        var restored = emptyMap<Int, AudioInputEnergy>()
        AudioInputHistoryStore(file, io).load { restored = it }
        io.drain()
        assertEquals(later, restored[android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO])
    }
}
