package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.audio.AudioCaptureEngine
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.audio.SwitchConfigResult
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import kotlinx.coroutines.flow.MutableStateFlow

class RecorderServiceMemoryTransitionGateTest {
    /** Oracle: a capture error after saving starts cannot leave controls disabled on SAVING. */
    @Test fun captureFailureDuringFormatSwitchClearsSavingNoticeInFinally() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        fun field(name: String) = RecorderService::class.java.getDeclaredField(name).apply {
            isAccessible = true
        }
        val engineField = field("_engine")
        val coordinatorField = field("_memoryCoordinator")
        @Suppress("UNCHECKED_CAST")
        val notice = field("_memoryNotice").get(null) as MutableStateFlow<MemorySwitchNotice>
        val previousEngine = engineField.get(null)
        val previousCoordinator = coordinatorField.get(null)
        val previousNotice = notice.value
        val engine = mock<AudioCaptureEngine>()
        val coordinator = mock<MemoryFormatSwitchCoordinator>()
        whenever(engine.isRunning()).thenReturn(true, false)
        whenever(engine.activeConfig).thenReturn(RecorderService.captureConfig)
        whenever(coordinator.profile).thenReturn(MemoryFormatSwitchCoordinator.MemoryProfile(
            SaveAudioFormat.AAC, RecorderService.captureConfig))
        whenever(coordinator.switchTo(any(), any())).thenReturn(
            MemoryFormatSwitchCoordinator.SwitchResult.FailedBeforeTurn(
                MemoryFormatSwitchCoordinator.Reason.SAVE))
        engineField.set(null, engine)
        coordinatorField.set(null, coordinator)
        try {
            mockStatic(android.os.SystemClock::class.java).use { clock ->
                clock.`when`<Long> { android.os.SystemClock.elapsedRealtime() }.thenReturn(1L)
                assertFalse(RecorderService.switchMemoryFormat(SaveAudioFormat.OPUS))
                assertEquals(MemorySwitchNotice.SWITCH_FAILED, notice.value)
            }
        } finally {
            notice.value = previousNotice
            coordinatorField.set(null, previousCoordinator)
            engineField.set(null, previousEngine)
        }
    }

    /**
     * Oracle: AAC quality changes must use the same occupied transition gate as format changes.
     * The old AAC direct path calls switchConfig while this gate is held on another thread.
     */
    @Test fun aacQualityChangeIsRefusedWhileFormatSwitchOwnsTheGate() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        fun field(name: String) = RecorderService::class.java.getDeclaredField(name).apply {
            isAccessible = true
        }
        val engineField = field("_engine")
        val coordinatorField = field("_memoryCoordinator")
        val gate = field("memoryTransitionLock").get(null) as ReentrantLock
        val previousEngine = engineField.get(null)
        val previousCoordinator = coordinatorField.get(null)
        val engine = mock<AudioCaptureEngine>()
        whenever(engine.isRunning()).thenReturn(true)
        whenever(engine.switchConfig(any(), any())).thenReturn(SwitchConfigResult.Applied)
        engineField.set(null, engine)
        coordinatorField.set(null, mock<MemoryFormatSwitchCoordinator>())
        val pool = Executors.newSingleThreadExecutor()
        gate.lock()
        try {
            val attempt = pool.submit<Boolean> {
                RecorderService.switchSettings(newPreset = QualityPreset.HIGH_FIDELITY)
            }
            assertFalse("concurrent quality change must be refused immediately",
                attempt.get(2, TimeUnit.SECONDS))
            assertTrue("microphone must not change while old AAC is saving",
                mockingDetails(engine).invocations.none { it.method.name == "switchConfig" })
        } finally {
            gate.unlock()
            pool.shutdownNow()
            coordinatorField.set(null, previousCoordinator)
            engineField.set(null, previousEngine)
        }
    }
}
