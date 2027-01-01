package cc.machado.audioblackbox.audio

import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import cc.machado.audioblackbox.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test

class AudioInputMonitorInstrumentedTest {
    @Test fun discoversRealInputsWithoutStartingAnotherRecorder() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val monitor = AudioInputMonitor.createIfEnabled(context, manager)
        assertNotNull(monitor)
        val active = checkNotNull(monitor)
        try {
            active.start()
            val expected = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .map { it.id to it.type }.toSet()
            assertFalse("CI emulator reported no input devices", expected.isEmpty())
            assertEquals(expected, active.registry.state.value.devices
                .map { it.key.id to it.key.type }.toSet())
            assertEquals(null, active.registry.state.value.actual)
        } finally {
            active.close()
        }
    }
}
