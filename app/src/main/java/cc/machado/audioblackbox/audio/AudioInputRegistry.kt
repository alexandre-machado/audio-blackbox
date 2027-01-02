package cc.machado.audioblackbox.audio

import android.media.AudioDeviceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.DoubleAdder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.LongAdder
import kotlin.math.log10
import kotlin.math.sqrt

/** An id is meaningful only while the device remains in this discovery generation. */
data class AudioInputKey(val id: Int, val type: Int, val generation: Long)

data class AudioInputDescriptor(val id: Int, val type: Int)

/** Raw accumulated energy; dBFS is calculated only by a display consumer. */
data class AudioInputEnergy(
    val sumSquares: Double,
    val sampleCount: Long,
    val collectedAtMillis: Long,
) {
    fun dbfs(): Float {
        if (sampleCount == 0L || sumSquares <= 0.0) return AudioLevel.MIN_DBFS
        return (20.0 * log10(sqrt(sumSquares / sampleCount) / 32768.0))
            .toFloat().coerceIn(AudioLevel.MIN_DBFS, 0f)
    }
}

data class AudioInputDevice(
    val key: AudioInputKey,
    /** Previous use of this connected input; null means no trustworthy PCM yet. */
    val previousEnergy: AudioInputEnergy?,
)

data class AudioInputState(
    val devices: List<AudioInputDevice> = emptyList(),
    /** A removed external input remains visible until another of its type appears. */
    val disconnected: List<AudioInputDevice> = emptyList(),
    /** Persisted user choice: null means Automatic; otherwise a usable AudioDeviceInfo type. */
    val selectedType: Int? = null,
    /** Unambiguous requested device key, or null for Automatic / disconnected / ambiguous. */
    val requested: AudioInputKey? = null,
    val requestedAvailable: Boolean = false,
    /** True only while a preferred route was requested on a live recorder and awaits confirmation. */
    val pendingConfirmation: Boolean = false,
    /** True after a confirmation timeout cleared the preference back to the system default. */
    val routeFallbackNotice: Boolean = false,
    /** Confirmed from the active recorder, never inferred from [requested]. */
    val actual: AudioInputKey? = null,
    val routeUnresolved: Boolean = false,
    val hasExternalInput: Boolean = false,
) {
    /** True when the saved choice is a specific input type that is not currently connected. */
    val selectedDisconnected: Boolean
        get() = selectedType != null && devices.none { it.key.type == selectedType }
}

/**
 * Pure device/route state and energy history. Framework discovery and diagnostics live outside
 * this class. Only [readToken] and [recordPcm] run on the capture thread. They use no Android API,
 * lock, allocation, or I/O. A block whose route changes during read is discarded.
 */
class AudioInputRegistry(
    private val builtInMicType: Int,
    private val wallClockMillis: () -> Long = System::currentTimeMillis,
    private val onCompleted: (Int, AudioInputEnergy) -> Unit = { _, _ -> },
) {
    private class Energy(val key: AudioInputKey) {
        val squares = DoubleAdder()
        val samples = LongAdder()
        val inFlight = AtomicInteger()

        fun snapshot(atMillis: Long): AudioInputEnergy? {
            val count = samples.sum()
            if (count == 0L) return null
            return AudioInputEnergy(squares.sum(), count, atMillis)
        }
    }

    private val lock = Any()
    private var nextGeneration = 1L
    private val connected = LinkedHashMap<AudioInputDescriptor, Energy>()
    /** Type is the deliberate privacy key: two headsets of one type share the latest average. */
    private val historyByType = HashMap<Int, AudioInputEnergy>()
    private val disconnectedByType = LinkedHashMap<Int, AudioInputDevice>()
    private var discoveredBuiltIns = emptySet<AudioInputDescriptor>()
    private var periodSquares = 0.0
    private var periodSamples = 0L
    private var selectedType: Int? = null
    private var requestedKey: AudioInputKey? = null
    private var pendingConfirmation = false
    private var routeFallbackNotice = false
    private var reportedDescriptor: AudioInputDescriptor? = null
    private var actualDescriptor: AudioInputDescriptor? = null
    private var routeUnresolved = false
    @Volatile private var activeEnergy: Energy? = null
    private val _state = MutableStateFlow(AudioInputState())
    val state: StateFlow<AudioInputState> = _state.asStateFlow()

    fun restoreHistory(restored: Map<Int, AudioInputEnergy>) = synchronized(lock) {
        for ((type, energy) in restored) {
            if (!isUsableType(type, builtInMicType)) continue
            if (energy.sampleCount <= 0 || energy.sumSquares < 0 || energy.collectedAtMillis < 0) continue
            historyByType.putIfAbsent(type, energy)
        }
        publish()
    }

    private fun completeCurrent() {
        val energy = activeEnergy ?: return
        activeEnergy = null
        while (energy.inFlight.get() != 0) Thread.yield()
        periodSquares += energy.squares.sum()
        periodSamples += energy.samples.sum()
        if (periodSamples > 0L) {
            val result = AudioInputEnergy(periodSquares, periodSamples, wallClockMillis())
            historyByType[energy.key.type] = result
            onCompleted(energy.key.type, result)
        }
        periodSquares = 0.0
        periodSamples = 0L
    }

    /** A periodic checkpoint protects the current use against process death without ending it. */
    fun persistActiveSnapshot() = synchronized(lock) {
        val descriptor = actualDescriptor ?: return@synchronized
        val old = activeEnergy ?: return@synchronized
        val fresh = Energy(old.key)
        connected[descriptor] = fresh
        activeEnergy = fresh
        while (old.inFlight.get() != 0) Thread.yield()
        periodSquares += old.squares.sum()
        periodSamples += old.samples.sum()
        if (periodSamples > 0L) onCompleted(old.key.type,
            AudioInputEnergy(periodSquares, periodSamples, wallClockMillis()))
    }

    private fun activateConfirmed() {
        val descriptor = actualDescriptor ?: return
        if (activeEnergy != null) return
        val old = connected.getValue(descriptor)
        val fresh = Energy(old.key)
        connected[descriptor] = fresh
        activeEnergy = fresh
    }

    /** Reuses a key only while the same unambiguous descriptor remains connected. */
    fun updateDevices(discovered: List<AudioInputDescriptor>) = synchronized(lock) {
        discoveredBuiltIns = discovered.filter { it.type == builtInMicType }.toSet()
        val eligible = discovered.filter { isUsableType(it.type, builtInMicType) }
        val counts = eligible.groupingBy { it }.eachCount()
        // Multiple internal mics are one user-facing device. Their raw ids still confirm a
        // routed built-in mic, but the card has one representative row.
        val representative = discoveredBuiltIns.minByOrNull { it.id }
        val unambiguous = (eligible.filter { it.type != builtInMicType && counts[it] == 1 } +
            listOfNotNull(representative)).toSet()
        if (actualDescriptor != null && actualDescriptor !in unambiguous) completeCurrent()
        for ((descriptor, energy) in connected) {
            if (descriptor !in unambiguous && isExternalType(descriptor.type))
                disconnectedByType[descriptor.type] = AudioInputDevice(
                    energy.key, historyByType[descriptor.type])
        }
        connected.keys.retainAll(unambiguous)
        for (descriptor in unambiguous) {
            if (descriptor !in connected) {
                connected[descriptor] = Energy(AudioInputKey(
                    descriptor.id, descriptor.type, nextGeneration++))
            }
            disconnectedByType.remove(descriptor.type)
        }
        if (actualDescriptor != null && actualDescriptor !in connected)
            reportedDescriptor = null
        actualDescriptor = reportedDescriptor?.let(::normaliseBuiltIn)?.takeIf { it in connected }
        routeUnresolved = reportedDescriptor != null && actualDescriptor == null
        refreshSelectedRequestedLocked()
        activateConfirmed()
        publish()
    }

    /** Removal callbacks invalidate keys even if Android reuses an id before the next query. */
    internal fun removedActualType(removed: List<AudioInputDescriptor>): Int? = synchronized(lock) {
        reportedDescriptor?.takeIf { it in removed }?.type
    }

    fun forgetDevices(removed: List<AudioInputDescriptor>) = synchronized(lock) {
        if (actualDescriptor in removed || reportedDescriptor in removed) completeCurrent()
        for (descriptor in removed) {
            val energy = connected.remove(descriptor)
            if (energy != null && isExternalType(descriptor.type))
                disconnectedByType[descriptor.type] = AudioInputDevice(
                    energy.key, historyByType[descriptor.type])
        }
        if (reportedDescriptor in removed) reportedDescriptor = null
        actualDescriptor = reportedDescriptor?.let(::normaliseBuiltIn)?.takeIf { it in connected }
        routeUnresolved = reportedDescriptor != null && actualDescriptor == null
        refreshSelectedRequestedLocked()
        activateConfirmed()
        publish()
    }

    /** Records a persisted type choice and resolves it only when unambiguous in [connected]. */
    fun selectType(type: Int?) = synchronized(lock) {
        selectedType = type?.takeIf { isUsableType(it, builtInMicType) }
        requestedKey = resolvePreferredDescriptorLocked()?.let(connected::get)?.key
        publish()
    }

    fun setPendingConfirmation(pending: Boolean) = synchronized(lock) {
        if (pendingConfirmation == pending) return@synchronized
        pendingConfirmation = pending
        publish()
    }

    fun setRouteFallbackNotice(visible: Boolean) = synchronized(lock) {
        if (routeFallbackNotice == visible) return@synchronized
        routeFallbackNotice = visible
        publish()
    }

    /** Returns the connected descriptor for [selectedType] only when exactly one input matches. */
    fun resolvePreferredDescriptor(): AudioInputDescriptor? = synchronized(lock) {
        resolvePreferredDescriptorLocked()
    }

    private fun resolvePreferredDescriptorLocked(): AudioInputDescriptor? {
        val chosen = selectedType ?: return null
        return connected.keys.filter { it.type == chosen }.singleOrNull()
    }

    private fun refreshSelectedRequestedLocked() {
        if (selectedType != null) {
            requestedKey = resolvePreferredDescriptorLocked()?.let(connected::get)?.key
        }
    }

    /** Records a request separately; it never makes the route appear confirmed. */
    fun requestedRoute(descriptor: AudioInputDescriptor?) = synchronized(lock) {
        requestedKey = descriptor?.let(connected::get)?.key
        publish()
    }

    /** The device must occur in the current discovery list or the route stays unresolved. */
    fun actualRoute(descriptor: AudioInputDescriptor?) = synchronized(lock) {
        val normalised = descriptor?.let(::normaliseBuiltIn)
        if (actualDescriptor != normalised) completeCurrent()
        reportedDescriptor = descriptor
        actualDescriptor = normalised?.takeIf { it in connected }
        routeUnresolved = descriptor != null && actualDescriptor == null
        activateConfirmed()
        publish()
    }

    private fun normaliseBuiltIn(descriptor: AudioInputDescriptor): AudioInputDescriptor =
        if (descriptor.type == builtInMicType && descriptor in discoveredBuiltIns)
            connected.keys.firstOrNull { it.type == builtInMicType } ?: descriptor
        else descriptor

    /** Called before AudioRecord.read(), after the recorder has been selected for that read. */
    internal fun readToken(): Any? = activeEnergy

    /** Called after a successful read; no work is done when no route is confirmed. */
    internal fun recordPcm(token: Any?, pcm: ByteArray, offset: Int, length: Int) {
        val energy = token as? Energy ?: return
        if (energy !== activeEnergy) return
        energy.inFlight.incrementAndGet()
        try {
            if (energy !== activeEnergy) return
            var sum = 0.0
            var count = 0L
            var i = offset
            val end = offset + length - 1
            while (i < end) {
                val sample = (pcm[i].toInt() and 0xff) or (pcm[i + 1].toInt() shl 8)
                sum += sample.toDouble() * sample
                count++
                i += 2
            }
            if (count == 0L) return
            energy.squares.add(sum)
            energy.samples.add(count)
        } finally {
            energy.inFlight.decrementAndGet()
        }
    }

    private fun publish() {
        val actual = actualDescriptor?.let(connected::get)?.key
        val disconnectedDevices = disconnectedByType.values.map { it.copy(
            previousEnergy = historyByType[it.key.type]) }.toMutableList()
        val chosen = selectedType
        if (chosen != null && connected.keys.none { it.type == chosen } &&
            chosen !in disconnectedByType) {
            // Keep a persisted choice visible across process restarts while it is absent.
            disconnectedDevices += AudioInputDevice(
                AudioInputKey(-chosen, chosen, 0L), historyByType[chosen])
        }
        _state.value = AudioInputState(
            devices = connected.values.map { AudioInputDevice(it.key,
                if (it.key == actual) null else historyByType[it.key.type]) },
            disconnected = disconnectedDevices,
            selectedType = chosen,
            requested = requestedKey,
            requestedAvailable = requestedKey != null && connected.values.any { it.key == requestedKey },
            pendingConfirmation = pendingConfirmation,
            routeFallbackNotice = routeFallbackNotice,
            actual = actual,
            routeUnresolved = routeUnresolved,
            hasExternalInput = connected.keys.any { isExternalType(it.type) },
        )
    }

    companion object {
        fun isExternalType(type: Int): Boolean = type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            type == AudioDeviceInfo.TYPE_BLE_HEADSET

        internal fun isUsableType(type: Int, builtInMicType: Int) =
            type == builtInMicType || isExternalType(type)
    }
}
