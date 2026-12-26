package cc.machado.audioblackbox.ui.dashboard

import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.telemetry.DeviceGauges
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** What each gauge says for a reading, and when it changes colour. */
@OptIn(ExperimentalCoroutinesApi::class)
class GaugeStripTest {
    private val original = Locale.getDefault()

    @Before fun useEnglish() = Locale.setDefault(Locale.US)

    @After fun restore() = Locale.setDefault(original)

    private fun values(reading: DeviceGauges) = gaugesFor(reading).map { it.value }
    private fun levels(reading: DeviceGauges) = gaugesFor(reading).map { it.level }

    @Test
    fun `no reading shows as no reading, never as a number`() {
        val gauges = gaugesFor(DeviceGauges())
        assertEquals(listOf("--", "--", "--", "--"), gauges.map { it.value })
        gauges.forEach { assertNull(it.fraction); assertEquals(GaugeLevel.NORMAL, it.level) }
    }

    @Test
    fun `values and dials follow the reading`() {
        val reading = DeviceGauges(64L shl 20, 256L shl 20, 78, false, 30, 32_000_000_000L, 128_000_000_000L)
        assertEquals(listOf("64M", "78%", "32G", "30°C"), values(reading))
        assertEquals(listOf(0.25f, 0.78f, 0.25f, 0.5f), gaugesFor(reading).map { it.fraction })
    }

    @Test
    fun `each gauge turns amber and red at its own limit`() {
        fun at(heapPercent: Long, battery: Int, free: Long, celsius: Int, charging: Boolean = false) =
            levels(DeviceGauges(heapPercent, 100, battery, charging, celsius, free, 128_000_000_000L))
        assertEquals(List(4) { GaugeLevel.NORMAL }, at(89, 21, 2_000_000_001L, 39))
        assertEquals(List(4) { GaugeLevel.CAUTION }, at(90, 20, 2_000_000_000L, 40))
        assertEquals(List(4) { GaugeLevel.CAUTION }, at(94, 11, 500_000_001L, 44))
        assertEquals(List(4) { GaugeLevel.WARNING }, at(95, 10, 500_000_000L, 45))
        assertEquals("a low battery on the charger needs nothing", GaugeLevel.NORMAL, at(10, 5, 9_000_000_000L, 30, charging = true)[1])
    }

    @Test
    fun `storage text stays within four characters and never rounds up`() {
        val cases = mapOf(
            0L to "0M", 499_999_999L to "499M", 999_999_999L to "999M", 1_000_000_000L to "1.0G",
            1_499_999_999L to "1.4G", 9_999_999_999L to "9.9G", 41_900_000_000L to "41G",
            999_999_999_999L to "999G", 1_900_000_000_000L to "1T",
        )
        for ((bytes, text) in cases) assertEquals(text, storageText(bytes))
        Locale.setDefault(Locale.forLanguageTag("pt-BR"))
        assertEquals("1,4G", storageText(1_400_000_000L))
    }

    @Test
    fun `battery readings Android did not give stay unknown`() {
        assertNull(DeviceGauges.batteryPercent(-1, 100))
        assertNull(DeviceGauges.batteryPercent(50, 0))
        assertEquals(50, DeviceGauges.batteryPercent(100, 200))
        assertNull(DeviceGauges.batteryCelsius(Int.MIN_VALUE))
        assertEquals(32, DeviceGauges.batteryCelsius(315))
        assertEquals(-5, DeviceGauges.batteryCelsius(-50))
        assertEquals(listOf("46°C", "-9°C", "-10°"), listOf(46, -9, -10).map(::celsiusText))
    }

    @Test
    fun `the phone is read only while the dashboard is on screen`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var reads = 0
            val vm = DashboardViewModel(gaugeReader = { DeviceGauges(batteryPercent = ++reads) }, gaugePollMillis = 10_000L)
            runCurrent()
            assertEquals("nobody is looking", 0, reads)
            val screen = launch { vm.gauges.collect {} }
            runCurrent()
            assertEquals(1, vm.gauges.value.batteryPercent)
            advanceTimeBy(10_001L)
            assertEquals(2, vm.gauges.value.batteryPercent)
            screen.cancel()
            advanceTimeBy(5_001L)
            val whenHidden = reads
            advanceTimeBy(60_000L)
            assertEquals("still reading after the screen was left", whenHidden, reads)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `codec spec is the bit rate the writers use`() {
        val specs = SaveAudioFormat.entries.associateWith { f -> QualityPreset.entries.map { codecSpec(f, it) } }
        assertEquals(listOf("AAC 64k", "AAC 64k", "AAC 128k"), specs[SaveAudioFormat.AAC])
        assertEquals(listOf("Opus 24k", "Opus 32k", "Opus 96k"), specs[SaveAudioFormat.OPUS])
        assertEquals("44.1 kHz", sampleRateSpec(QualityPreset.HIGH_FIDELITY))
    }
}
