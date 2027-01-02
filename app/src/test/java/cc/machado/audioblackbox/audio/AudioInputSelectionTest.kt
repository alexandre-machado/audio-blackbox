package cc.machado.audioblackbox.audio

import android.media.AudioDeviceInfo
import android.media.AudioRecord
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.ui.settings.AudioInputRowStatus
import cc.machado.audioblackbox.ui.settings.audioInputRowStatus
import cc.machado.audioblackbox.ui.settings.isAudioInputRowSelected
import cc.machado.audioblackbox.ui.settings.shouldShowAudioInputCard
import cc.machado.audioblackbox.ui.settings.showsReturnNotice
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Deterministic JVM tests for test-version live microphone selection (issue #588, part 2b).
 * Every test states its explicit oracle and runs without sleeps or retries.
 */
class AudioInputSelectionTest {
    @Before fun onlyInTheTestVersion() = assumeTrue(BuildConfig.IS_TEST_VERSION)

    @get:Rule val temp = TemporaryFolder()

    private val cfg = AudioConfig(sampleRateHz = 16_000, channelCount = 1,
        bufferDurationMinutes = 1)
    private val phoneDesc = AudioInputDescriptor(1, AudioDeviceInfo.TYPE_BUILTIN_MIC)
    private val btDesc = AudioInputDescriptor(8, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
    private val wiredDesc = AudioInputDescriptor(9, AudioDeviceInfo.TYPE_WIRED_HEADSET)

    private fun deviceInfo(descriptor: AudioInputDescriptor): AudioDeviceInfo = mock<AudioDeviceInfo>().also {
        whenever(it.id).thenReturn(descriptor.id)
        whenever(it.type).thenReturn(descriptor.type)
    }

    private fun recorder(read: (ByteArray) -> Int): AudioRecord = mock<AudioRecord>().also { r ->
        whenever(r.state).thenReturn(AudioRecord.STATE_INITIALIZED)
        whenever(r.recordingState).thenReturn(AudioRecord.RECORDSTATE_RECORDING)
        whenever(r.setPreferredDevice(anyOrNull())).thenReturn(true)
        whenever(r.read(any<ByteArray>(), any(), any())).thenAnswer { call ->
            read(call.getArgument(0))
        }
    }

    private fun await(message: String, condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < until) Thread.yield()
        assertTrue(message, condition())
    }

    private class FakeTimer {
        data class Task(val dueAtNanos: Long, val action: () -> Unit, var cancelled: Boolean = false)
        val tasks = mutableListOf<Task>()

        fun schedule(nowNanos: () -> Long, delayMillis: Long, action: () -> Unit): AudioInputCancellable {
            val task = Task(nowNanos() + TimeUnit.MILLISECONDS.toNanos(delayMillis), action)
            tasks += task
            return AudioInputCancellable { task.cancelled = true }
        }

        fun fireDue(nowNanos: Long) {
            val due = tasks.filter { !it.cancelled && it.dueAtNanos <= nowNanos }
            tasks.removeAll(due)
            due.forEach { it.action() }
        }

        fun activeCount(): Int = tasks.count { !it.cancelled }
    }

    private fun newController(
        registry: AudioInputRegistry,
        devices: () -> Map<AudioInputDescriptor, AudioDeviceInfo>,
        engine: AudioCaptureEngine? = null,
        applyActive: ((AudioDeviceInfo?) -> AudioInputApplyResult)? = null,
        applyNew: ((Any, AudioDeviceInfo) -> AudioInputApplyResult)? = null,
        isRecording: () -> Boolean = { engine?.state?.value is CaptureState.Recording },
        stored: () -> Int? = { null },
        onSave: (Int?) -> Unit = {},
        timer: FakeTimer = FakeTimer(),
        nowNanos: () -> Long = { 1_000_000_000L },
        logs: MutableList<String> = mutableListOf(),
    ): AudioInputRouteController<AudioDeviceInfo> = AudioInputRouteController(
        isTestVersion = true,
        builtInMicType = AudioDeviceInfo.TYPE_BUILTIN_MIC,
        registry = registry,
        loadPreference = stored,
        savePreference = onSave,
        resolveDevice = { descriptor -> devices()[descriptor] },
        applyToActiveRecorder = applyActive ?: { dev ->
            engine?.setPreferredInputDevice(dev) ?: AudioInputApplyResult.NoActiveRecorder
        },
        applyToNewRecorder = applyNew ?: { rec, dev ->
            try {
                AudioInputApplyResult.Applied((rec as AudioRecord).setPreferredDevice(dev))
            } catch (failure: Throwable) {
                AudioInputApplyResult.Failed(failure.javaClass.simpleName)
            }
        },
        isRecording = isRecording,
        workerExecutor = Executor { it.run() },
        scheduleTimeout = { delayMs, action -> timer.schedule(nowNanos, delayMs, action) },
        elapsedRealtimeNanos = nowNanos,
        log = { synchronized(logs) { logs += it } },
        onClearEngineReturnNotice = { engine?.clearInputReturnedToDevice() },
    )

    /**
     * Oracle: switching input during live PCM capture must call setPreferredDevice on the single
     * already-open AudioRecord without opening a second one, keep prior RingBuffer bytes intact,
     * and continue writing subsequent PCM blocks into the same buffer.
     */
    @Test fun switchingDuringPcmCaptureUsesSameAudioRecordAndPreservesPriorAudio() {
        val before = byteArrayOf(1, 2, 3, 4)
        val after = byteArrayOf(5, 6, 7, 8)
        val allowAfter = CountDownLatch(1)
        val reads = AtomicInteger()
        val record = recorder { dest ->
            when (reads.getAndIncrement()) {
                0 -> { before.copyInto(dest); before.size }
                1 -> {
                    check(allowAfter.await(5, TimeUnit.SECONDS))
                    after.copyInto(dest); after.size
                }
                else -> 0
            }
        }
        val opens = AtomicInteger()
        val engine = AudioCaptureEngine(
            config = cfg,
            minBufferSizeProvider = { 4_096 },
            audioRecordFactory = { _, _ -> opens.incrementAndGet(); record },
            recoveryEnabled = true,
            recoveryAllowed = { true },
            readStallTimeoutMillis = 30_000L,
            zeroReadTimeoutMillis = 30_000L,
            elapsedRealtimeNanos = System::nanoTime,
            captureNanoTime = System::nanoTime,
        )
        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        val phone = deviceInfo(phoneDesc)
        val bt = deviceInfo(btDesc)
        registry.updateDevices(listOf(phoneDesc, btDesc))
        registry.actualRoute(phoneDesc)
        val logs = mutableListOf<String>()
        val controller = newController(
            registry = registry,
            devices = { mapOf(phoneDesc to phone, btDesc to bt) },
            engine = engine,
            logs = logs,
        )
        engine.installAudioInputRegistry(registry)
        engine.installPreferredInputBeforeStart(controller::applyPreferenceBeforeStart)
        try {
            engine.start()
            await("initial PCM bytes captured") {
                engine.snapshot(60_000)?.data?.contentEquals(before) == true
            }
            controller.selectUserChoice(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            verify(record, times(1)).setPreferredDevice(bt)
            assertEquals(1, opens.get())
            assertTrue(registry.state.value.pendingConfirmation)

            registry.actualRoute(btDesc)
            controller.onRouteObserved(registry.state.value.actual)
            assertFalse(registry.state.value.pendingConfirmation)

            allowAfter.countDown()
            await("subsequent PCM bytes appended to same ring") {
                engine.snapshot(60_000)?.data?.size == before.size + after.size
            }
            assertArrayEquals(before + after, engine.snapshot(60_000)!!.data)
            assertEquals(1, opens.get())
            assertTrue(logs.any { it.contains("action=confirmed") && it.contains("confirm_ms=") })
        } finally {
            allowAfter.countDown()
            engine.stop()
        }
    }

    /**
     * Oracle: switching input during live in-memory OGG (Opus) capture must call setPreferredDevice
     * on the single open AudioRecord, keep the exact same MemorySession and frame stream, and
     * never trigger MemoryFormatSwitchCoordinator's session or input-transition factories.
     */
    @Test fun switchingDuringOpusMemoryCaptureKeepsSameSessionAndStream() {
        val before = byteArrayOf(10, 0, 11, 0)
        val after = byteArrayOf(12, 0, 13, 0)
        val allowAfter = CountDownLatch(1)
        val reads = AtomicInteger()
        val record = recorder { dest ->
            when (reads.getAndIncrement()) {
                0 -> { before.copyInto(dest); before.size }
                1 -> {
                    check(allowAfter.await(5, TimeUnit.SECONDS))
                    after.copyInto(dest); after.size
                }
                else -> 0
            }
        }
        val session = mock<MemoryFormatSwitchCoordinator.MemorySession>()
        whenever(session.profile).thenReturn(MemoryFormatSwitchCoordinator.MemoryProfile(
            SaveAudioFormat.OPUS, cfg))
        whenever(session.offerGap(any(), any())).thenReturn(true)
        val frames = mutableListOf<ByteArray>()
        whenever(session.offerFrame(any<ByteArray>(), any(), any(), any())).thenAnswer { call ->
            val bytes = call.getArgument<ByteArray>(0)
            val offset = call.getArgument<Int>(1)
            val length = call.getArgument<Int>(2)
            synchronized(frames) { frames += bytes.copyOfRange(offset, offset + length) }
            MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED
        }
        val coordinator = MemoryFormatSwitchCoordinator(
            session,
            MemoryFormatSwitchCoordinator.SessionFactory {
                error("microphone switch must not create a new Opus session")
            },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                error("microphone switch must not invoke memory format switch")
            },
            {},
        )
        val opens = AtomicInteger()
        val engine = AudioCaptureEngine(
            config = cfg,
            minBufferSizeProvider = { 4_096 },
            audioRecordFactory = { _, _ -> opens.incrementAndGet(); record },
            recoveryEnabled = true,
            recoveryAllowed = { true },
            readStallTimeoutMillis = 30_000L,
            zeroReadTimeoutMillis = 30_000L,
            elapsedRealtimeNanos = System::nanoTime,
            captureNanoTime = System::nanoTime,
        )
        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        val phone = deviceInfo(phoneDesc)
        val bt = deviceInfo(btDesc)
        registry.updateDevices(listOf(phoneDesc, btDesc))
        registry.actualRoute(phoneDesc)
        val controller = newController(
            registry = registry,
            devices = { mapOf(phoneDesc to phone, btDesc to bt) },
            engine = engine,
        )
        engine.installAudioInputRegistry(registry)
        engine.installPreferredInputBeforeStart(controller::applyPreferenceBeforeStart)
        engine.installMemoryCoordinator(coordinator)
        try {
            engine.start(opusMemory = true)
            await("first Opus frame delivered") { synchronized(frames) { frames.size == 1 } }
            controller.selectUserChoice(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            verify(record, times(1)).setPreferredDevice(bt)
            assertEquals(1, opens.get())
            assertTrue(coordinator.activeSession === session)

            allowAfter.countDown()
            await("second Opus frame delivered to same session") {
                synchronized(frames) { frames.size == 2 }
            }
            assertArrayEquals(before + after, synchronized(frames) { frames[0] + frames[1] })
            assertEquals(1, opens.get())
            assertTrue(coordinator.activeSession === session)
        } finally {
            allowAfter.countDown()
            engine.stop()
        }
    }

    /**
     * Oracle: when AudioRecord.setPreferredDevice returns false or throws an exception (either
     * before startRecording or during live switching), recording must continue uninterrupted on
     * the default route and the failure must be logged.
     */
    @Test fun setPreferredDeviceReturningFalseOrThrowingKeepsRecordingOnDefault() {
        for (shouldThrow in listOf(false, true)) {
            val before = byteArrayOf(3, 4, 5, 6)
            val after = byteArrayOf(7, 8, 9, 10)
            val allowAfter = CountDownLatch(1)
            val reads = AtomicInteger()
            val record = recorder { dest ->
                when (reads.getAndIncrement()) {
                    0 -> { before.copyInto(dest); before.size }
                    1 -> {
                        check(allowAfter.await(5, TimeUnit.SECONDS))
                        after.copyInto(dest); after.size
                    }
                    else -> 0
                }
            }
            if (shouldThrow) {
                whenever(record.setPreferredDevice(anyOrNull())).thenThrow(IllegalStateException("rejected"))
            } else {
                whenever(record.setPreferredDevice(anyOrNull())).thenReturn(false)
            }
            val engine = AudioCaptureEngine(
                config = cfg,
                minBufferSizeProvider = { 4_096 },
                audioRecordFactory = { _, _ -> record },
                recoveryEnabled = true,
                recoveryAllowed = { true },
                readStallTimeoutMillis = 30_000L,
                zeroReadTimeoutMillis = 30_000L,
                elapsedRealtimeNanos = System::nanoTime,
                captureNanoTime = System::nanoTime,
            )
            val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
            val phone = deviceInfo(phoneDesc)
            val bt = deviceInfo(btDesc)
            registry.updateDevices(listOf(phoneDesc, btDesc))
            registry.actualRoute(phoneDesc)
            val logs = mutableListOf<String>()
            val controller = newController(
                registry = registry,
                devices = { mapOf(phoneDesc to phone, btDesc to bt) },
                engine = engine,
                stored = { AudioDeviceInfo.TYPE_BLUETOOTH_SCO },
                logs = logs,
            )
            controller.ensurePreferenceLoaded()
            engine.installAudioInputRegistry(registry)
            engine.installPreferredInputBeforeStart(controller::applyPreferenceBeforeStart)
            try {
                engine.start()
                await("start continued on default despite setPreferredDevice failure") {
                    engine.state.value is CaptureState.Recording &&
                        engine.snapshot(60_000)?.data?.contentEquals(before) == true
                }
                assertFalse(registry.state.value.pendingConfirmation)

                controller.selectUserChoice(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
                assertFalse(registry.state.value.pendingConfirmation)
                assertTrue(engine.state.value is CaptureState.Recording)

                allowAfter.countDown()
                await("capture kept flowing after live setPreferredDevice failure") {
                    engine.snapshot(60_000)?.data?.size == before.size + after.size
                }
                assertArrayEquals(before + after, engine.snapshot(60_000)!!.data)
                val expectedToken = if (shouldThrow) "result=error:IllegalStateException" else "result=false"
                assertTrue("diagnostic log must record $expectedToken",
                    logs.any { it.contains("action=set_preferred") && it.contains(expectedToken) })
            } finally {
                allowAfter.countDown()
                engine.stop()
            }
        }
    }

    /**
     * Oracle: if a requested route is never confirmed within 5 s (fake clock), the controller
     * clears the AudioRecord preference to null, keeps the user's saved choice intact, shows the
     * return notice, logs the timeout, and schedules no retry loop.
     */
    @Test fun unconfirmedRouteClearsPreferenceAfterFiveSecondsWithoutRetryLoop() {
        val now = AtomicLong(10_000_000_000L)
        val timer = FakeTimer()
        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        val phone = deviceInfo(phoneDesc)
        val bt = deviceInfo(btDesc)
        val usb = deviceInfo(AudioInputDescriptor(11, AudioDeviceInfo.TYPE_USB_HEADSET))
        registry.updateDevices(listOf(phoneDesc, btDesc))
        registry.actualRoute(phoneDesc)
        val applied = mutableListOf<AudioDeviceInfo?>()
        var savedChoice: Int? = null
        val logs = mutableListOf<String>()
        val controller = newController(
            registry = registry,
            devices = { mapOf(phoneDesc to phone, btDesc to bt,
                AudioInputDescriptor(11, AudioDeviceInfo.TYPE_USB_HEADSET) to usb) },
            applyActive = { dev -> applied += dev; AudioInputApplyResult.Applied(true) },
            isRecording = { true },
            onSave = { savedChoice = it },
            timer = timer,
            nowNanos = now::get,
            logs = logs,
        )

        controller.selectUserChoice(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        assertEquals(listOf<AudioDeviceInfo?>(bt), applied)
        assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, savedChoice)
        assertTrue(registry.state.value.pendingConfirmation)
        assertFalse(registry.state.value.routeFallbackNotice)

        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(4_999L))
        timer.fireDue(now.get())
        assertEquals("must not clear before 5 s", listOf<AudioDeviceInfo?>(bt), applied)
        assertTrue(registry.state.value.pendingConfirmation)

        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(1L))
        timer.fireDue(now.get())
        assertEquals(listOf<AudioDeviceInfo?>(bt, null), applied)
        assertEquals("saved choice must remain on Bluetooth", AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            registry.state.value.selectedType)
        assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, savedChoice)
        assertFalse(registry.state.value.pendingConfirmation)
        assertTrue(registry.state.value.routeFallbackNotice)
        assertEquals("no retry timer may be scheduled after timeout", 0, timer.activeCount())
        assertTrue(logs.any { it.contains("action=confirm_timeout") && it.contains("requested=type=7") })

        // Advancing time and attaching an unrelated device must not trigger a retry loop.
        now.addAndGet(TimeUnit.SECONDS.toNanos(60))
        timer.fireDue(now.get())
        registry.updateDevices(listOf(phoneDesc, btDesc,
            AudioInputDescriptor(11, AudioDeviceInfo.TYPE_USB_HEADSET)))
        controller.onDevicesAdded(setOf(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertEquals(listOf<AudioDeviceInfo?>(bt, null), applied)
    }

    /**
     * Oracle: when the chosen headset disconnects, part 2a recovery keeps recording on the device
     * mic while preserving the saved choice; when the headset reconnects, preference is reapplied
     * once to the open recorder without opening a third recorder or losing prior audio.
     */
    @Test fun chosenHeadsetDisconnectsRecoversAndReappliesOnceOnReconnect() {
        val before = byteArrayOf(1, 1, 1, 1)
        val middle = byteArrayOf(2, 2, 2, 2)
        val after = byteArrayOf(3, 3, 3, 3)
        val allowDisconnect = CountDownLatch(1)
        val allowAfterReconnect = CountDownLatch(1)
        val firstReads = AtomicInteger()
        val first = recorder { dest ->
            when (firstReads.getAndIncrement()) {
                0 -> { before.copyInto(dest); before.size }
                else -> {
                    check(allowDisconnect.await(5, TimeUnit.SECONDS))
                    AudioRecord.ERROR_DEAD_OBJECT
                }
            }
        }
        val secondReads = AtomicInteger()
        val second = recorder { dest ->
            when (secondReads.getAndIncrement()) {
                0 -> { middle.copyInto(dest); middle.size }
                1 -> {
                    check(allowAfterReconnect.await(5, TimeUnit.SECONDS))
                    after.copyInto(dest); after.size
                }
                else -> 0
            }
        }
        val phone = deviceInfo(phoneDesc)
        val bt1 = deviceInfo(btDesc)
        val bt2Desc = AudioInputDescriptor(14, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        val bt2 = deviceInfo(bt2Desc)
        whenever(second.routedDevice).thenReturn(phone)

        val liveDevices = linkedMapOf(phoneDesc to phone, btDesc to bt1)
        val prefFile = File(temp.newFolder("pref"), "audio_input_preference.txt")
        val prefStore = AudioInputPreferenceStore(prefFile, Executor { it.run() })
        prefStore.save(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)

        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        registry.updateDevices(listOf(phoneDesc, btDesc))
        registry.actualRoute(btDesc)
        val logs = mutableListOf<String>()
        val opens = AtomicInteger()
        val engine = AudioCaptureEngine(
            config = cfg,
            minBufferSizeProvider = { 4_096 },
            audioRecordFactory = { _, _ -> if (opens.getAndIncrement() == 0) first else second },
            recoveryEnabled = true,
            recoveryAllowed = { true },
            readStallTimeoutMillis = 30_000L,
            zeroReadTimeoutMillis = 30_000L,
            retryDelayMillis = { 0L },
            elapsedRealtimeNanos = System::nanoTime,
            captureNanoTime = System::nanoTime,
        )
        val controller = newController(
            registry = registry,
            devices = { liveDevices.toMap() },
            engine = engine,
            stored = prefStore::loadSync,
            onSave = prefStore::save,
            logs = logs,
        )
        controller.ensurePreferenceLoaded()
        engine.installAudioInputRegistry(registry)
        engine.installPreferredInputBeforeStart(controller::applyPreferenceBeforeStart)
        try {
            engine.start()
            await("initial audio captured on chosen headset") {
                engine.snapshot(60_000)?.data?.contentEquals(before) == true
            }
            verify(first, times(1)).setPreferredDevice(bt1)

            // Headset drops: remove from connected devices and trigger 2a recovery.
            liveDevices.remove(btDesc)
            registry.forgetDevices(listOf(btDesc))
            controller.onDevicesRemoved(listOf(btDesc))
            registry.updateDevices(listOf(phoneDesc))
            engine.notifyInputRouteLost(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            allowDisconnect.countDown()

            await("2a recovery resumed on built-in mic") {
                engine.snapshot(60_000)?.data?.size == before.size + middle.size &&
                    engine.state.value is CaptureState.Recording
            }
            assertTrue("return notice must be active after fallback to built-in mic",
                engine.inputReturnedToDevice.value)
            registry.actualRoute(phoneDesc)
            controller.onRouteObserved(registry.state.value.actual)
            assertEquals("saved choice stays on Bluetooth across outage",
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO, prefStore.loadSync())
            assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, registry.state.value.selectedType)
            verify(second, never()).setPreferredDevice(bt1)

            // Headset reconnects with a new port id: preference reapplied once on the open recorder.
            liveDevices[bt2Desc] = bt2
            registry.updateDevices(listOf(phoneDesc, bt2Desc))
            controller.onDevicesAdded(setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
            verify(second, times(1)).setPreferredDevice(bt2)
            assertEquals("reconnection must not open a third AudioRecord", 2, opens.get())
            assertTrue(logs.any { it.contains("trigger=reconnected") && it.contains("requested=type=7") })

            registry.actualRoute(bt2Desc)
            controller.onRouteObserved(registry.state.value.actual)
            assertFalse(engine.inputReturnedToDevice.value)
            assertFalse(registry.state.value.pendingConfirmation)

            allowAfterReconnect.countDown()
            await("audio after reconnection appended cleanly") {
                engine.snapshot(60_000)?.data?.size == before.size + middle.size + after.size
            }
            assertArrayEquals(before + middle + after, engine.snapshot(60_000)!!.data)
        } finally {
            allowDisconnect.countDown()
            allowAfterReconnect.countDown()
            engine.stop()
        }
    }

    /**
     * Oracle: when two connected inputs share the saved type, resolution must stay on the system
     * default (null) rather than guessing one of the two devices.
     */
    @Test fun twoDevicesOfSameTypeStayOnSystemDefault() {
        val usb1Desc = AudioInputDescriptor(10, AudioDeviceInfo.TYPE_USB_HEADSET)
        val usb2Desc = AudioInputDescriptor(11, AudioDeviceInfo.TYPE_USB_HEADSET)
        val phone = deviceInfo(phoneDesc)
        val usb1 = deviceInfo(usb1Desc)
        val usb2 = deviceInfo(usb2Desc)
        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        registry.updateDevices(listOf(phoneDesc, usb1Desc, usb2Desc))

        val applied = mutableListOf<AudioDeviceInfo?>()
        val logs = mutableListOf<String>()
        val controller = newController(
            registry = registry,
            devices = { mapOf(phoneDesc to phone, usb1Desc to usb1, usb2Desc to usb2) },
            stored = { AudioDeviceInfo.TYPE_USB_HEADSET },
            applyActive = { dev -> applied += dev; AudioInputApplyResult.Applied(true) },
            isRecording = { true },
            logs = logs,
        )
        controller.ensurePreferenceLoaded()
        assertNull("two USB mics are ambiguous and must resolve to default",
            registry.resolvePreferredDescriptor())

        val freshRecord = recorder { 0 }
        controller.applyPreferenceBeforeStart(freshRecord, "start")
        verify(freshRecord, never()).setPreferredDevice(anyOrNull())

        controller.onDevicesAdded(setOf(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertTrue("reconnection with two matching devices must not apply either", applied.isEmpty())
        assertTrue(logs.any { it.contains("reason=ambiguous") })
    }

    /**
     * Oracle: a recorder opened by start or quality switch receives setPreferredDevice BEFORE
     * startRecording. Recovery from a chosen input that failed while still listed must NOT ask for
     * it again, or the recording would never return to the device microphone; once the input
     * reconnects it is trusted again.
     */
    @Test fun failedListedInputIsNotRequestedByRecoveryUntilItReconnects() {
        val firstReads = AtomicInteger()
        val first = recorder { dest ->
            if (firstReads.getAndIncrement() == 0) {
                byteArrayOf(1, 2, 3, 4).copyInto(dest); 4
            } else AudioRecord.ERROR_DEAD_OBJECT
        }
        val secondReads = AtomicInteger()
        val second = recorder { dest ->
            if (secondReads.getAndIncrement() == 0) {
                byteArrayOf(5, 6, 7, 8).copyInto(dest); 4
            } else 0
        }
        val thirdReads = AtomicInteger()
        val third = recorder { dest ->
            if (thirdReads.getAndIncrement() == 0) {
                byteArrayOf(9, 10, 11, 12).copyInto(dest); 4
            } else 0
        }
        val phone = deviceInfo(phoneDesc)
        val wired = deviceInfo(wiredDesc)
        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        registry.updateDevices(listOf(phoneDesc, wiredDesc))
        val opens = AtomicInteger()
        val engine = AudioCaptureEngine(
            config = cfg,
            minBufferSizeProvider = { 4_096 },
            audioRecordFactory = { _, _ ->
                when (opens.getAndIncrement()) {
                    0 -> first
                    1 -> second
                    else -> third
                }
            },
            recoveryEnabled = true,
            recoveryAllowed = { true },
            readStallTimeoutMillis = 30_000L,
            zeroReadTimeoutMillis = 30_000L,
            retryDelayMillis = { 0L },
            elapsedRealtimeNanos = System::nanoTime,
            captureNanoTime = System::nanoTime,
        )
        val controller = newController(
            registry = registry,
            devices = { mapOf(phoneDesc to phone, wiredDesc to wired) },
            engine = engine,
            stored = { AudioDeviceInfo.TYPE_WIRED_HEADSET },
        )
        controller.ensurePreferenceLoaded()
        engine.installAudioInputRegistry(registry)
        engine.installPreferredInputBeforeStart(controller::applyPreferenceBeforeStart)
        try {
            engine.start()
            await("recovery recorder delivered audio") {
                engine.snapshot(60_000)?.data?.size == 8
            }
            val firstOrder = inOrder(first)
            firstOrder.verify(first).setPreferredDevice(wired)
            firstOrder.verify(first).startRecording()

            verify(second, never()).setPreferredDevice(wired)
            verify(second, times(1)).setPreferredDevice(phone)
            assertTrue("the owner sees the return notice", registry.state.value.routeFallbackNotice)
            assertEquals(AudioDeviceInfo.TYPE_WIRED_HEADSET, registry.state.value.selectedType)

            controller.onDevicesAdded(setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET))
            // Applied at once while recording, or on the return to recording if still recovering.
            await("recording is back") { engine.state.value is CaptureState.Recording }
            controller.onCaptureResumed()
            verify(second, times(1)).setPreferredDevice(wired)

            assertTrue(engine.switchConfig(cfg.copy(sampleRateHz = 48_000)) is SwitchConfigResult.Applied)
            await("quality switch recorder delivered audio") {
                engine.snapshot(60_000)?.data?.size == 12
            }
            val qualityOrder = inOrder(third)
            qualityOrder.verify(third).setPreferredDevice(wired)
            qualityOrder.verify(third).startRecording()
        } finally {
            engine.stop()
        }
    }

    /**
     * Oracle: an input that reconnects while the recording is paused or recovering is requested
     * exactly once when recording is back, and a further resume does not repeat the request.
     */
    @Test fun inputReconnectedWhilePausedIsRequestedOnceOnResume() {
        val wired = deviceInfo(wiredDesc)
        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        registry.updateDevices(listOf(phoneDesc, wiredDesc))
        registry.actualRoute(phoneDesc)
        var recording = false
        val requested = mutableListOf<AudioDeviceInfo?>()
        val controller = newController(registry = registry,
            devices = { mapOf(wiredDesc to wired) },
            applyActive = { requested += it; AudioInputApplyResult.Applied(true) },
            isRecording = { recording },
            stored = { AudioDeviceInfo.TYPE_WIRED_HEADSET })
        controller.ensurePreferenceLoaded()

        controller.onDevicesAdded(setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET))
        assertTrue("nothing is requested while paused", requested.isEmpty())
        recording = true
        controller.onCaptureResumed()
        controller.onCaptureResumed()
        assertEquals(listOf<AudioDeviceInfo?>(wired), requested)
        assertTrue(registry.state.value.pendingConfirmation)
    }

    /**
     * Oracle: in Automatic the system default may be a silent headset. A recovery that brought no
     * audio is followed by one on the device microphone, then the default again; audio resets it,
     * and a headset that reconnects gives the default back to the open recorder.
     */
    @Test fun automaticRecoveryLeavesASilentDefaultInput() {
        val phone = deviceInfo(phoneDesc)
        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        registry.updateDevices(listOf(phoneDesc, wiredDesc))
        val prepared = mutableListOf<AudioDeviceInfo>()
        val active = mutableListOf<AudioDeviceInfo?>()
        val controller = newController(registry = registry,
            devices = { mapOf(phoneDesc to phone) },
            applyNew = { _, device -> prepared += device; AudioInputApplyResult.Applied(true) },
            applyActive = { active += it; AudioInputApplyResult.Applied(true) },
            isRecording = { true })
        controller.applyPreferenceBeforeStart(Any(), AudioInputRouteController.TRIGGER_START)
        controller.applyPreferenceBeforeStart(Any(), AudioInputRouteController.TRIGGER_RECOVERY)
        assertTrue("start and first recovery use the system default", prepared.isEmpty())
        controller.applyPreferenceBeforeStart(Any(), AudioInputRouteController.TRIGGER_RECOVERY)
        assertEquals(listOf(phone), prepared)
        controller.onCaptureResumed()
        controller.onDevicesAdded(setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET))
        assertEquals("default restored on reconnection", listOf<AudioDeviceInfo?>(null), active)
        controller.applyPreferenceBeforeStart(Any(), AudioInputRouteController.TRIGGER_RECOVERY)
        assertEquals("audio restarted the count", 1, prepared.size)
    }

    /** Oracle: a tap while a new recorder is being prepared still reaches that recorder, once. */
    @Test fun choiceMadeWhileARecorderIsPreparedReachesIt() {
        val wired = deviceInfo(wiredDesc)
        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        registry.updateDevices(listOf(phoneDesc, wiredDesc))
        val active = mutableListOf<AudioDeviceInfo?>()
        val controller = newController(registry = registry,
            devices = { mapOf(wiredDesc to wired) },
            applyActive = { active += it; AudioInputApplyResult.Applied(true) },
            isRecording = { true },
            stored = { AudioDeviceInfo.TYPE_WIRED_HEADSET })
        controller.ensurePreferenceLoaded()
        controller.applyPreferenceBeforeStart(mock<AudioRecord>(), "quality_switch")
        controller.selectUserChoice(null)
        assertEquals("reached only the old recorder", 1, active.size)
        controller.onRecorderAttached()
        controller.onRecorderAttached()
        assertEquals(listOf<AudioDeviceInfo?>(null, null), active)
    }

    /** Oracle: pausing before the route is confirmed keeps the request and confirms after resume;
     * the return notice never contradicts a headset in use and ends with the recording. */
    @Test fun pauseKeepsTheRequestAndTheNoticeMatchesTheRealMicrophone() {
        val wired = deviceInfo(wiredDesc)
        val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        registry.updateDevices(listOf(phoneDesc, wiredDesc))
        registry.actualRoute(phoneDesc)
        val active = mutableListOf<AudioDeviceInfo?>()
        val controller = newController(registry = registry,
            devices = { mapOf(wiredDesc to wired) },
            applyActive = { active += it; AudioInputApplyResult.Applied(true) },
            isRecording = { true })
        controller.selectUserChoice(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        controller.onCaptureInactive(paused = true)
        assertFalse(registry.state.value.pendingConfirmation)
        controller.onCaptureResumed()
        assertTrue(registry.state.value.pendingConfirmation)
        assertEquals(listOf<AudioDeviceInfo?>(wired, wired), active)

        registry.setRouteFallbackNotice(true)
        assertTrue(showsReturnNotice(registry.state.value, true))
        registry.actualRoute(wiredDesc)
        assertFalse(showsReturnNotice(registry.state.value, true))
        controller.onCaptureInactive()
        assertFalse(registry.state.value.routeFallbackNotice)
    }

    /**
     * Oracle: an unconfirmed chosen input must NEVER report IN_USE (shows CONNECTING while
     * pending and CONNECTED after fallback), while the confirmed actual route reports IN_USE.
     * Also checks card visibility when a saved choice is disconnected and preference persistence
     * storing only the integer type.
     */
    @Test fun uiStateNeverMarksUnconfirmedChoiceAsInUseAndShowsDisconnectedSavedChoice() {
        val phoneKey = AudioInputKey(1, AudioDeviceInfo.TYPE_BUILTIN_MIC, 1L)
        val btKey = AudioInputKey(8, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2L)
        val wiredKey = AudioInputKey(9, AudioDeviceInfo.TYPE_WIRED_HEADSET, 3L)
        val phoneDevice = AudioInputDevice(phoneKey, null)
        val btDevice = AudioInputDevice(btKey, null)
        val wiredDevice = AudioInputDevice(wiredKey, null)

        val pendingState = AudioInputState(
            devices = listOf(phoneDevice, btDevice),
            selectedType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            requested = btKey,
            requestedAvailable = true,
            pendingConfirmation = true,
            actual = phoneKey,
            hasExternalInput = true,
        )
        val btPendingStatus = audioInputRowStatus(
            state = pendingState, device = btDevice, connected = true,
            recording = true, paused = false, noMicrophone = false,
        )
        assertEquals(AudioInputRowStatus.CONNECTING, btPendingStatus)
        assertNotEquals(AudioInputRowStatus.IN_USE, btPendingStatus)
        assertEquals(AudioInputRowStatus.IN_USE, audioInputRowStatus(
            state = pendingState, device = phoneDevice, connected = true,
            recording = true, paused = false, noMicrophone = false,
        ))

        val timedOutState = pendingState.copy(pendingConfirmation = false, routeFallbackNotice = true)
        assertEquals(AudioInputRowStatus.CONNECTED, audioInputRowStatus(
            state = timedOutState, device = btDevice, connected = true,
            recording = true, paused = false, noMicrophone = false,
        ))

        val confirmedState = pendingState.copy(pendingConfirmation = false, actual = btKey)
        assertEquals(AudioInputRowStatus.IN_USE, audioInputRowStatus(
            state = confirmedState, device = btDevice, connected = true,
            recording = true, paused = false, noMicrophone = false,
        ))

        // Saved choice disconnected on cold start: card stays visible and chosen row explains return.
        val absentChoiceState = AudioInputState(
            devices = listOf(phoneDevice),
            disconnected = listOf(btDevice, wiredDevice),
            selectedType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            actual = phoneKey,
            hasExternalInput = false,
        )
        assertTrue(absentChoiceState.selectedDisconnected)
        assertTrue(shouldShowAudioInputCard(isTestVersion = true, state = absentChoiceState, recovering = false))
        assertFalse(shouldShowAudioInputCard(isTestVersion = false, state = absentChoiceState, recovering = true))
        assertTrue(isAudioInputRowSelected(absentChoiceState, btDevice, connected = false))
        assertFalse(isAudioInputRowSelected(absentChoiceState, wiredDevice, connected = false))
        assertEquals(AudioInputRowStatus.DISCONNECTED_RETURNS, audioInputRowStatus(
            state = absentChoiceState, device = btDevice, connected = false,
            recording = true, paused = false, noMicrophone = false,
        ))
        assertEquals(AudioInputRowStatus.DISCONNECTED, audioInputRowStatus(
            state = absentChoiceState, device = wiredDevice, connected = false,
            recording = true, paused = false, noMicrophone = false,
        ))

        // Preference store persists only Automatic or a usable type int.
        val prefFile = File(temp.newFolder("store"), "audio_input_preference.txt")
        val store = AudioInputPreferenceStore(prefFile, Executor { it.run() })
        assertNull(store.loadSync())
        store.save(AudioDeviceInfo.TYPE_BUILTIN_MIC)
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_MIC.toString(), prefFile.readText().trim())
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_MIC,
            AudioInputPreferenceStore(prefFile, Executor { it.run() }).loadSync())
        store.save(null)
        assertNull(AudioInputPreferenceStore(prefFile, Executor { it.run() }).loadSync())
    }
}
