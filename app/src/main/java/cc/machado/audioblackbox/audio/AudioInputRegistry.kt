package cc.machado.audioblackbox.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.DoubleAdder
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
    /** Null requests the Android default. Part 1 never changes this value. */
    val requested: AudioInputKey? = null,
    val requestedAvailable: Boolean = false,
    /** Confirmed from the active recorder, never inferred from [requested]. */
    val actual: AudioInputKey? = null,
    val routeUnresolved: Boolean = false,
    val hasExternalInput: Boolean = false,
)

/**
 * Pure device/route state and energy history. Framework discovery and diagnostics live outside
 * this class. Only [readToken] and [recordPcm] run on the capture thread. They use no Android API,
 * lock, allocation, or I/O. A block whose route changes during read is discarded.
 */
class AudioInputRegistry(
    private val builtInMicType: Int,
    private val wallClockMillis: () -> Long = System::currentTimeMillis,
) {
    private class Energy(val key: AudioInputKey) {
        val squares = DoubleAdder()
        val samples = LongAdder()
        var lastUsedAtMillis: Long? = null

        fun snapshot(): AudioInputEnergy? {
            val count = samples.sum()
            val at = lastUsedAtMillis ?: return null
            if (count == 0L) return null
            return AudioInputEnergy(squares.sum(), count, at)
        }
    }

    private val lock = Any()
    private var nextGeneration = 1L
    private val connected = LinkedHashMap<AudioInputDescriptor, Energy>()
    private var requestedKey: AudioInputKey? = null
    private var reportedDescriptor: AudioInputDescriptor? = null
    private var actualDescriptor: AudioInputDescriptor? = null
    private var routeUnresolved = false
    @Volatile private var activeEnergy: Energy? = null
    private val _state = MutableStateFlow(AudioInputState())
    val state: StateFlow<AudioInputState> = _state.asStateFlow()

    /** Reuses a key only while the same unambiguous descriptor remains connected. */
    fun updateDevices(discovered: List<AudioInputDescriptor>) = synchronized(lock) {
        val previouslyConfirmed = actualDescriptor
        val counts = discovered.groupingBy { it }.eachCount()
        val unambiguous = discovered.filter { counts[it] == 1 }.toSet()
        connected.keys.retainAll(unambiguous)
        for (descriptor in unambiguous) {
            if (descriptor !in connected) {
                connected[descriptor] = Energy(AudioInputKey(
                    descriptor.id, descriptor.type, nextGeneration++))
            }
        }
        if (previouslyConfirmed != null && previouslyConfirmed !in connected)
            reportedDescriptor = null
        actualDescriptor = reportedDescriptor?.takeIf { it in connected }
        routeUnresolved = reportedDescriptor != null && actualDescriptor == null
        activeEnergy = actualDescriptor?.let(connected::get)
        publish()
    }

    /** Removal callbacks invalidate keys even if Android reuses an id before the next query. */
    fun forgetDevices(removed: List<AudioInputDescriptor>) = synchronized(lock) {
        for (descriptor in removed) connected.remove(descriptor)
        if (reportedDescriptor in removed) reportedDescriptor = null
        actualDescriptor = reportedDescriptor?.takeIf { it in connected }
        routeUnresolved = reportedDescriptor != null && actualDescriptor == null
        activeEnergy = actualDescriptor?.let(connected::get)
        publish()
    }

    /** Records a request separately; it never makes the route appear confirmed. */
    fun requestedRoute(descriptor: AudioInputDescriptor?) = synchronized(lock) {
        requestedKey = descriptor?.let(connected::get)?.key
        publish()
    }

    /** The device must occur in the current discovery list or the route stays unresolved. */
    fun actualRoute(descriptor: AudioInputDescriptor?) = synchronized(lock) {
        if (actualDescriptor != descriptor)
            actualDescriptor?.let(connected::get)?.lastUsedAtMillis = wallClockMillis()
        reportedDescriptor = descriptor
        actualDescriptor = descriptor?.takeIf { it in connected }
        routeUnresolved = descriptor != null && actualDescriptor == null
        activeEnergy = actualDescriptor?.let(connected::get)
        publish()
    }

    /** Called before AudioRecord.read(), after the recorder has been selected for that read. */
    internal fun readToken(): Any? = activeEnergy

    /** Called after a successful read; no work is done when no route is confirmed. */
    internal fun recordPcm(token: Any?, pcm: ByteArray, offset: Int, length: Int) {
        val energy = token as? Energy ?: return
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
        if (count == 0L || energy !== activeEnergy) return
        energy.squares.add(sum)
        energy.samples.add(count)
    }

    private fun publish() {
        val actual = actualDescriptor?.let(connected::get)?.key
        _state.value = AudioInputState(
            devices = connected.values.map { AudioInputDevice(it.key,
                if (it.key == actual) null else it.snapshot()) },
            requested = requestedKey,
            requestedAvailable = requestedKey != null && connected.values.any { it.key == requestedKey },
            actual = actual,
            routeUnresolved = routeUnresolved,
            hasExternalInput = connected.keys.any { it.type != builtInMicType },
        )
    }
}
