package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.audio.AudioCaptureEngine
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.audio.SwitchConfigResult
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.mockito.Mockito.mockingDetails
import org.mockito.kotlin.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever

class RecorderServiceMemoryTransitionGateTest {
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
