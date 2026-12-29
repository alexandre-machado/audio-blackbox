package cc.machado.audioblackbox.measurement

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.os.Bundle
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.service.RecorderService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class MemoryMeasurementInstrumentedTest {
    @Test fun privateMeasurementLogIsBoundedAndKeepsNewestSample() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = MemoryMeasurementLog.file(context)
        file.delete()
        repeat(150) { index -> MemoryMeasurementLog.append(context, "sample=$index " + "x".repeat(480)) }
        val text = file.readText()
        assertTrue("log exceeded 64 KiB: ${file.length()}", file.length() <= 64 * 1024)
        assertTrue(text.contains("ABMEM sample=149"))
        assertTrue("old samples should rotate out", !text.contains("ABMEM sample=0 "))
    }

    @Test fun shortMeasurementOnEmulatorDoesNotChangeRecordingConfig() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val config = RecorderService.captureConfig
        val state = RecorderService.captureState.value
        val latch = CountDownLatch(1)
        var report = ""
        val runner = MemoryMeasurementRunner(context, maxChunks = 8, includeOpus = false)
        runner.start(false, progress = {}, done = { report = it; latch.countDown() })
        try {
            assertTrue("Short emulator measurement timed out", latch.await(180, TimeUnit.SECONDS))
        } finally { runner.cancel() }
        assertTrue(report, report.contains("RSS anonymous+swap before="))
        assertTrue(report, report.contains("Run 1: allocated="))
        // A warmed JVM can reuse resident pages for some 8 MiB trials. At least one
        // verified >=90% rise proves that the load touches physical pages; the old
        // first/last-byte load never produced a valid trial on this emulator.
        assertTrue("No trial occupied physical RAM: $report", report.lines().any {
            it.contains("allocated=") && it.contains("load=VALID")
        })
        assertEquals(config, RecorderService.captureConfig)
        assertEquals(state, RecorderService.captureState.value)
        assertTrue(MemoryMeasurementLog.file(context).readText().contains("ABMEM Run 1:"))
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
            putString("stream", "EMULATOR MEMORY MEASUREMENT (8 MiB cap, Opus excluded):\n$report")
        })
    }
}
