package cc.machado.audioblackbox.service

import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** #590: exercise the real Service method, not only AutomaticMemoryLifetime.close(). */
@RunWith(AndroidJUnit4::class)
class RecorderServiceDestroyInstrumentedTest {
    @Test fun onDestroyReturnsWhileMeasurementHoldsManagerLock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val service = RecorderService()
        // A detached instance keeps this test independent from microphone/foreground admission,
        // while onDestroy itself remains the real production method and runs on the UI thread.
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
            .apply { isAccessible = true }.invoke(service, context)
        RecorderService::class.java.getDeclaredField("audioManager")
            .apply { isAccessible = true }.set(service,
                context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        val lifetime = RecorderService::class.java.getDeclaredField("automaticMemoryLifetime")
            .apply { isAccessible = true }.get(service) as AutomaticMemoryLifetime
        val managerEntered = CountDownLatch(1)
        val releaseManager = CountDownLatch(1)
        val destroyReturned = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val manager = Thread {
            try {
                lifetime.withManagerLock {
                    managerEntered.countDown()
                    check(releaseManager.await(20, TimeUnit.SECONDS))
                }
            } catch (error: Throwable) { failure.set(error) }
        }
        val destroy = Thread {
            try {
                instrumentation.runOnMainSync {
                    service.onDestroy()
                    destroyReturned.countDown()
                }
            } catch (error: Throwable) { failure.set(error) }
        }
        try {
            manager.start()
            assertTrue("measurement did not enter the manager lock",
                managerEntered.await(5, TimeUnit.SECONDS))
            destroy.start()
            assertTrue("RecorderService.onDestroy waited for the measurement lock; ${failure.get()}",
                destroyReturned.await(5, TimeUnit.SECONDS))
            assertTrue("service lifetime was not closed", lifetime.closed)
        } finally {
            releaseManager.countDown()
            manager.join(5_000)
            if (destroy.isAlive) destroy.join(5_000)
        }
        failure.get()?.let { throw AssertionError("Service destruction failed", it) }
    }
}
