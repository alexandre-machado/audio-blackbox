package cc.machado.audioblackbox.service

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticMemoryLifetimeTest {
    @Test fun closingServiceDoesNotWaitForManagerLockHeldByMeasurement() {
        val lifetime = AutomaticMemoryLifetime()
        val managerEntered = CountDownLatch(1)
        val releaseManager = CountDownLatch(1)
        val closeReturned = CountDownLatch(1)
        val manager = Thread {
            lifetime.withManagerLock {
                managerEntered.countDown()
                check(releaseManager.await(5, TimeUnit.SECONDS))
            }
        }
        val destroy = Thread {
            lifetime.close()
            closeReturned.countDown()
        }
        try {
            manager.start()
            assertTrue("manager did not enter its lock", managerEntered.await(5, TimeUnit.SECONDS))
            destroy.start()
            assertTrue("service destruction waited for the measurement lock",
                closeReturned.await(1, TimeUnit.SECONDS))
            assertTrue(lifetime.closed)
        } finally {
            releaseManager.countDown()
            manager.join(5_000)
            if (destroy.isAlive) destroy.join(5_000)
        }
    }
}
