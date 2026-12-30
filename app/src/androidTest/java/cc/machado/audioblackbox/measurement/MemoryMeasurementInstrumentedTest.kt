package cc.machado.audioblackbox.measurement

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.os.Bundle
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.service.RecorderService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.Random

@RunWith(AndroidJUnit4::class)
class MemoryMeasurementInstrumentedTest {
    private val context
        get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() {
        MemoryMeasurementLog.file(context).delete()
        MemoryMeasurementLog.longFile(context).delete()
    }

    @After fun tearDown() {
        MemoryMeasurementLog.beginRun(context, longRun = false)
        MemoryMeasurementLog.file(context).delete()
        MemoryMeasurementLog.longFile(context).delete()
    }

    @Test fun privateMeasurementLogIsBoundedAndKeepsNewestSample() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = MemoryMeasurementLog.file(context)
        MemoryMeasurementLog.beginRun(context, longRun = false)
        repeat(150) { index -> MemoryMeasurementLog.append(context, "sample=$index " + "x".repeat(480)) }
        val text = file.readText()
        assertTrue("short log exceeded 24 KiB: ${file.length()}", file.length() <= 24 * 1024)
        assertTrue(text.contains("ABMEM sample=149"))
        assertTrue("old samples should rotate out", !text.contains("ABMEM sample=0 "))
    }

    @Test fun longRunHeaderSurvivesFiveMinuteSamples() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        MemoryMeasurementLog.beginRun(context, longRun = false)
        MemoryMeasurementLog.append(context, "older short run")
        MemoryMeasurementLog.beginRun(context, longRun = true)
        MemoryMeasurementLog.append(context, "long header")
        repeat(97) { minute ->
            MemoryMeasurementLog.append(context, "minute=${minute * 5} " + "x".repeat(140))
        }
        val text = MemoryMeasurementLog.longFile(context).readText()
        assertTrue(text.contains("ABMEM long header"))
        assertTrue(text.contains("ABMEM minute=480"))
        assertTrue(!text.contains("older short run"))
        assertTrue(MemoryMeasurementLog.file(context).readText().contains("older short run"))
        assertTrue(MemoryMeasurementLog.file(context).length() + MemoryMeasurementLog.longFile(context).length() <= 64 * 1024)
    }

    @Test fun shortMeasurementOnEmulatorDoesNotChangeRecordingConfig() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val config = RecorderService.captureConfig
        val state = RecorderService.captureState.value
        val latch = CountDownLatch(1)
        var report = ""
        // Pin a fully touched 64 MiB calibration load. Other instrumented tests can
        // leave reusable resident heap pages behind; the small 8 MiB probe alone
        // then has no reliable RSS delta even though every page is written.
        val guard = ArrayList<ByteArray>(64)
        val random = Random(2912)
        repeat(64) { guard.add(MemoryMeasurementLoad.filledChunk(random)) }
        val runner = MemoryMeasurementRunner(context, maxChunks = 8, includeOpus = false)
        try {
            assertTrue(runner.start(false, progress = {}, done = { report = it; latch.countDown() }))
            assertTrue("Short emulator measurement timed out", latch.await(
                MemoryMeasurementPolicy.SHORT_LIMIT_MS / 1_000 + 30, TimeUnit.SECONDS))
            assertTrue(report, report.contains("RSS anonymous+swap before="))
            assertTrue(report, report.contains("Run 1 attempt 1: allocated="))
            // A valid >=90% rise proves physical occupancy; first/last-byte writes fail it.
            assertTrue("No trial occupied physical RAM: $report", report.lines().any {
                it.contains("allocated=") && it.contains("load=VALID")
            })
            assertEquals(config, RecorderService.captureConfig)
            assertEquals(state, RecorderService.captureState.value)
            assertTrue(MemoryMeasurementLog.file(context).readText().contains("ABMEM Run 1 attempt 1:"))
            InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                putString("stream", "EMULATOR MEMORY MEASUREMENT (8 MiB cap, 64 MiB pinned calibration, Opus excluded):\n$report")
            })
        } finally {
            runner.cancel()
            guard.clear()
            System.gc()
        }
    }
}
