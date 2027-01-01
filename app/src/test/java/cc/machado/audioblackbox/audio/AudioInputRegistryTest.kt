package cc.machado.audioblackbox.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioInputRegistryTest {
    private val phone = AudioInputDescriptor(1, 15)
    private val headset = AudioInputDescriptor(8, 7)

    @Test fun releaseGateNeverConstructsTheFrameworkMonitor() {
        var factoryCalls = 0
        val disabled = AudioInputMonitor.forBuild(false) {
            factoryCalls++
            Any()
        }
        assertNull(disabled)
        assertEquals(0, factoryCalls)
        assertTrue(AudioInputMonitor.forBuild(true) {
            factoryCalls++
            Any()
        } != null)
        assertEquals(1, factoryCalls)
    }

    @Test fun discoveryAddsAndRemovesAnInputWithoutReusingItsHistory() {
        val registry = AudioInputRegistry(builtInMicType = phone.type)
        registry.updateDevices(listOf(phone))
        assertFalse(registry.state.value.hasExternalInput)
        registry.updateDevices(listOf(phone, headset))
        assertTrue(registry.state.value.hasExternalInput)
        val firstKey = registry.state.value.devices.single { it.key.id == headset.id }.key
        registry.actualRoute(headset)
        val token = registry.readToken()
        registry.recordPcm(token, pcm(16384, -16384), 0, 4)
        registry.actualRoute(phone)
        assertTrue(registry.state.value.devices.single { it.key == firstKey }.previousEnergy != null)

        registry.updateDevices(listOf(phone))
        assertFalse(registry.state.value.hasExternalInput)
        registry.updateDevices(listOf(phone, headset))
        val reconnected = registry.state.value.devices.single { it.key.id == headset.id }
        assertTrue(reconnected.key.generation > firstKey.generation)
        assertNull(reconnected.previousEnergy)

        // A remove/add pair can complete before getDevices() observes the gap. The callback
        // still invalidates the old key even when the next snapshot has the same id and type.
        registry.actualRoute(headset)
        val reusedIdKey = registry.state.value.actual
        registry.forgetDevices(listOf(headset))
        registry.updateDevices(listOf(phone, headset))
        assertTrue(registry.state.value.devices.single { it.key.id == headset.id }.key != reusedIdKey)
        assertNull("a recycled id must not confirm an old route", registry.state.value.actual)

        registry.actualRoute(headset)
        registry.updateDevices(listOf(phone))
        registry.updateDevices(listOf(phone, headset))
        assertNull("a missing device must be confirmed again", registry.state.value.actual)
    }

    @Test fun requestedAndActualRoutesRemainDistinct() {
        val registry = AudioInputRegistry(phone.type)
        registry.updateDevices(listOf(phone, headset))
        registry.requestedRoute(headset)
        registry.actualRoute(phone)
        assertEquals(headset.id, registry.state.value.requested?.id)
        assertTrue(registry.state.value.requestedAvailable)
        assertEquals(phone.id, registry.state.value.actual?.id)
        registry.forgetDevices(listOf(headset))
        registry.updateDevices(listOf(phone))
        assertEquals(headset.id, registry.state.value.requested?.id)
        assertFalse(registry.state.value.requestedAvailable)
        registry.actualRoute(AudioInputDescriptor(99, headset.type))
        assertNull(registry.state.value.actual)
        assertTrue(registry.state.value.routeUnresolved)
        registry.updateDevices(listOf(phone, headset, AudioInputDescriptor(99, headset.type)))
        assertEquals(99, registry.state.value.actual?.id)
        assertFalse(registry.state.value.routeUnresolved)
    }

    @Test fun averageUsesPcmEnergyAndDiscardsAmbiguousOrStaleReads() {
        val registry = AudioInputRegistry(phone.type, wallClockMillis = { 123_456L })
        registry.updateDevices(listOf(phone, headset))
        registry.actualRoute(headset)
        val token = registry.readToken()
        registry.recordPcm(token, pcm(0, 32767), 0, 4)
        registry.actualRoute(phone)
        val energy = registry.state.value.devices.single { it.key.id == headset.id }.previousEnergy!!
        assertEquals(2L, energy.sampleCount)
        assertEquals(32767.0 * 32767.0, energy.sumSquares, 0.01)
        assertEquals(123_456L, energy.collectedAtMillis)
        assertEquals(-3.01f, energy.dbfs(), 0.05f)
        registry.recordPcm(token, pcm(32767, 32767), 0, 4)
        registry.actualRoute(headset)
        registry.actualRoute(phone)
        assertEquals(energy,
            registry.state.value.devices.single { it.key.id == headset.id }.previousEnergy!!)

        registry.updateDevices(listOf(phone, headset, headset))
        assertEquals(listOf(phone.id), registry.state.value.devices.map { it.key.id })
        assertFalse(registry.state.value.hasExternalInput)
    }

    private fun pcm(vararg samples: Int): ByteArray = ByteArray(samples.size * 2).also { bytes ->
        for ((index, sample) in samples.withIndex()) {
            bytes[index * 2] = sample.toByte()
            bytes[index * 2 + 1] = (sample shr 8).toByte()
        }
    }
}
