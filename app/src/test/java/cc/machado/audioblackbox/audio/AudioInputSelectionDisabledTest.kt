package cc.machado.audioblackbox.audio

import android.media.AudioDeviceInfo
import android.media.AudioRecord
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.ui.settings.shouldShowAudioInputCard
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Store-version isolation checks for microphone selection (issue #588, part 2b).
 * Runs in both test and final builds without assumeTrue(BuildConfig.IS_TEST_VERSION).
 */
class AudioInputSelectionDisabledTest {
    private val phoneDesc = AudioInputDescriptor(1, AudioDeviceInfo.TYPE_BUILTIN_MIC)
    private val btDesc = AudioInputDescriptor(8, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)

    private fun deviceInfo(descriptor: AudioInputDescriptor): AudioDeviceInfo = mock<AudioDeviceInfo>().also {
        whenever(it.id).thenReturn(descriptor.id)
        whenever(it.type).thenReturn(descriptor.type)
    }

    private fun recorder(read: (ByteArray) -> Int): AudioRecord = mock<AudioRecord>().also { r ->
        whenever(r.state).thenReturn(AudioRecord.STATE_INITIALIZED)
        whenever(r.recordingState).thenReturn(AudioRecord.RECORDSTATE_RECORDING)
        whenever(r.read(any<ByteArray>(), any(), any())).thenAnswer { call ->
            read(call.getArgument(0))
        }
    }

    private fun await(message: String, condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < until) Thread.yield()
        assertTrue(message, condition())
    }

    /**
     * Oracle: with isTestVersion=false (store build), the route controller must never read or
     * write the preference store, never call AudioRecord.setPreferredDevice, never log input
     * routing events, and never expose the AudioInput card.
     */
    @Test fun storeVersionNeverReadsPreferenceOrCallsSetPreferredDevice() {
        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        val phone = deviceInfo(phoneDesc)
        val bt = deviceInfo(btDesc)
        registry.updateDevices(listOf(phoneDesc, btDesc))
        val preferenceReads = AtomicInteger()
        val preferenceWrites = AtomicInteger()
        val logs = mutableListOf<String>()
        val activeRecord = recorder { 0 }
        val newRecord = recorder { 0 }

        val controller = AudioInputRouteController<AudioDeviceInfo>(
            isTestVersion = false,
            builtInMicType = AudioDeviceInfo.TYPE_BUILTIN_MIC,
            registry = registry,
            loadPreference = { preferenceReads.incrementAndGet(); AudioDeviceInfo.TYPE_BLUETOOTH_SCO },
            savePreference = { preferenceWrites.incrementAndGet() },
            resolveDevice = { if (it == btDesc) bt else phone },
            applyToActiveRecorder = { dev ->
                AudioInputApplyResult.Applied(activeRecord.setPreferredDevice(dev))
            },
            applyToNewRecorder = { rec, dev ->
                AudioInputApplyResult.Applied((rec as AudioRecord).setPreferredDevice(dev))
            },
            isRecording = { true },
            workerExecutor = Executor { it.run() },
            scheduleTimeout = { _, _ -> AudioInputCancellable {} },
            elapsedRealtimeNanos = { 1_000L },
            log = { logs += it },
        )

        assertNull(controller.ensurePreferenceLoaded())
        controller.loadPreferenceAsync()
        controller.selectUserChoice(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        controller.applyPreferenceBeforeStart(newRecord, "start")
        controller.onDevicesAdded(setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        controller.onRouteObserved(registry.state.value.devices.last().key)

        assertEquals("store build must never read saved preference", 0, preferenceReads.get())
        assertEquals("store build must never write saved preference", 0, preferenceWrites.get())
        verify(activeRecord, never()).setPreferredDevice(anyOrNull())
        verify(newRecord, never()).setPreferredDevice(anyOrNull())
        assertTrue("store build must emit no input selection logs", logs.isEmpty())
        assertNull(registry.state.value.selectedType)
        assertFalse(shouldShowAudioInputCard(isTestVersion = false,
            state = registry.state.value, recovering = true))
    }

    /**
     * Oracle: in a non-test build, AudioCaptureEngine.setPreferredInputDevice is a no-op that
     * never touches AudioRecord.setPreferredDevice, and starting capture never calls it.
     */
    @Test fun storeBuildEngineNeverCallsSetPreferredDevice() {
        val reads = AtomicInteger()
        val record = recorder { dest ->
            if (reads.getAndIncrement() == 0) {
                byteArrayOf(1, 2, 3, 4).copyInto(dest); 4
            } else 0
        }
        val engine = AudioCaptureEngine(
            config = AudioConfig(sampleRateHz = 16_000, channelCount = 1, bufferDurationMinutes = 1),
            minBufferSizeProvider = { 1_280 },
            audioRecordFactory = { _, _ -> record },
            recoveryEnabled = false,
            captureNanoTime = System::nanoTime,
        )
        try {
            engine.start()
            await("engine captured audio without setting preferred device") {
                engine.snapshot(60_000)?.data?.size == 4
            }
            if (!BuildConfig.IS_TEST_VERSION) {
                assertEquals(AudioInputApplyResult.NoActiveRecorder,
                    engine.setPreferredInputDevice(deviceInfo(btDesc)))
            }
            verify(record, never()).setPreferredDevice(anyOrNull())
        } finally {
            engine.stop()
        }
    }
}
