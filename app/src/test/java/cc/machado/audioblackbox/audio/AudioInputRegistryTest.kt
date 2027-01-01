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
        val previous = registry.state.value.devices.single { it.key == firstKey }.previousEnergy!!

        registry.updateDevices(listOf(phone))
        assertFalse(registry.state.value.hasExternalInput)
        assertEquals(previous, registry.state.value.disconnected.single().previousEnergy)
        registry.updateDevices(listOf(phone, headset))
        val reconnected = registry.state.value.devices.single { it.key.id == headset.id }
        assertTrue(reconnected.key.generation > firstKey.generation)
        assertEquals(previous, reconnected.previousEnergy)
        assertTrue(registry.state.value.disconnected.isEmpty())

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

    @Test fun telephonyAndUnknownTypesNeitherOpenCardNorReplaceDisconnectedHeadset() {
        val telephony = AudioInputDescriptor(3, android.media.AudioDeviceInfo.TYPE_TELEPHONY)
        val submix = AudioInputDescriptor(4, android.media.AudioDeviceInfo.TYPE_REMOTE_SUBMIX)
        val unknown = AudioInputDescriptor(5, 999)
        val registry = AudioInputRegistry(phone.type)
        registry.updateDevices(listOf(phone, telephony, submix, unknown))
        assertFalse(registry.state.value.hasExternalInput)
        assertEquals(listOf(phone.id), registry.state.value.devices.map { it.key.id })
        registry.updateDevices(listOf(phone, headset, telephony, submix))
        assertTrue(registry.state.value.hasExternalInput)
        registry.forgetDevices(listOf(headset))
        registry.updateDevices(listOf(phone, telephony, submix))
        assertFalse(registry.state.value.hasExternalInput)
        assertEquals(headset.type, registry.state.value.disconnected.single().key.type)
    }

    @Test fun onlyUsableExternalMicrophoneTypesAreListed() {
        val accepted = listOf(
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
            android.media.AudioDeviceInfo.TYPE_USB_DEVICE,
            android.media.AudioDeviceInfo.TYPE_USB_ACCESSORY,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            android.media.AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        val rejected = listOf(
            android.media.AudioDeviceInfo.TYPE_TELEPHONY,
            android.media.AudioDeviceInfo.TYPE_REMOTE_SUBMIX,
            android.media.AudioDeviceInfo.TYPE_FM_TUNER,
            999,
        )
        val registry = AudioInputRegistry(phone.type)
        registry.updateDevices(listOf(phone) + accepted.mapIndexed { i, type ->
            AudioInputDescriptor(10 + i, type)
        } + rejected.mapIndexed { i, type -> AudioInputDescriptor(30 + i, type) })
        assertEquals((listOf(phone.type) + accepted).toSet(),
            registry.state.value.devices.map { it.key.type }.toSet())
    }

    @Test fun lastContinuousUseReplacesTheEarlierMeanAndItsTimestampTogether() {
        var clock = 100L
        val completed = mutableListOf<AudioInputEnergy>()
        val registry = AudioInputRegistry(phone.type, wallClockMillis = { clock },
            onCompleted = { type, energy ->
                assertEquals(headset.type, type)
                completed += energy
            })
        registry.updateDevices(listOf(phone, headset))
        registry.actualRoute(headset)
        registry.recordPcm(registry.readToken(), pcm(32767, 32767), 0, 4)
        registry.actualRoute(phone)
        val loud = registry.state.value.devices.single { it.key.id == headset.id }.previousEnergy!!
        assertEquals(100L, loud.collectedAtMillis)
        clock = 200L
        registry.actualRoute(headset)
        registry.recordPcm(registry.readToken(), pcm(0, 0), 0, 4)
        registry.actualRoute(phone)
        val quiet = registry.state.value.devices.single { it.key.id == headset.id }.previousEnergy!!
        assertEquals(2L, quiet.sampleCount)
        assertEquals(0.0, quiet.sumSquares, 0.0)
        assertEquals(200L, quiet.collectedAtMillis)
        assertEquals(listOf(loud, quiet), completed)
    }

    @Test fun restoredMeanFollowsTypeAcrossPortIdButNeverConfirmsTheRoute() {
        val prior = AudioInputEnergy(100.0, 2, 123L)
        val registry = AudioInputRegistry(phone.type)
        registry.restoreHistory(mapOf(headset.type to prior, 999 to prior))
        registry.updateDevices(listOf(phone, AudioInputDescriptor(91, headset.type)))
        assertEquals(prior, registry.state.value.devices.single { it.key.type == headset.type }.previousEnergy)
        assertNull(registry.state.value.actual)
        assertFalse(registry.state.value.devices.any { it.key.type == 999 })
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

    @Test fun twoInternalMicrophonesUseOneCardRowAndEitherRouteConfirmsIt() {
        val otherMic = AudioInputDescriptor(2, phone.type)
        val registry = AudioInputRegistry(phone.type)
        registry.updateDevices(listOf(otherMic, phone, headset))
        assertEquals(1, registry.state.value.devices.count { it.key.type == phone.type })
        registry.actualRoute(otherMic)
        assertEquals(phone.id, registry.state.value.actual?.id)
        registry.forgetDevices(listOf(otherMic))
        registry.updateDevices(listOf(phone, headset))
        assertEquals(1, registry.state.value.devices.count { it.key.type == phone.type })
    }

    @Test fun removalOfAnotherInputDoesNotSignalLossOfTheCurrentRoute() {
        val anotherHeadset = AudioInputDescriptor(9,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET)
        val registry = AudioInputRegistry(phone.type)
        registry.updateDevices(listOf(phone, headset, anotherHeadset))
        registry.actualRoute(headset)
        assertNull(registry.removedActualType(listOf(anotherHeadset)))
        assertEquals(headset.type, registry.removedActualType(listOf(headset)))
    }

    @Test fun periodicCheckpointIncludesOnlyRealSamplesAndDoesNotEndTheUse() {
        val completed = mutableListOf<AudioInputEnergy>()
        val registry = AudioInputRegistry(phone.type, wallClockMillis = { 100L },
            onCompleted = { _, energy -> completed += energy })
        registry.updateDevices(listOf(phone, headset))
        registry.actualRoute(headset)
        registry.recordPcm(registry.readToken(), pcm(1000, 1000), 0, 4)
        registry.persistActiveSnapshot()
        assertEquals(1, completed.size)
        assertEquals(2L, completed.single().sampleCount)
        assertEquals(headset.type, registry.state.value.actual?.type)
        registry.recordPcm(registry.readToken(), pcm(0, 0), 0, 4)
        registry.actualRoute(phone)
        assertEquals(4L, completed.last().sampleCount)
        assertEquals(2_000_000.0, completed.last().sumSquares, 0.0)
    }

    private fun pcm(vararg samples: Int): ByteArray = ByteArray(samples.size * 2).also { bytes ->
        for ((index, sample) in samples.withIndex()) {
            bytes[index * 2] = sample.toByte()
            bytes[index * 2 + 1] = (sample shr 8).toByte()
        }
    }
}
