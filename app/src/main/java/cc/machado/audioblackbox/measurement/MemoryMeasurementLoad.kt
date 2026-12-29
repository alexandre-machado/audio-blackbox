package cc.machado.audioblackbox.measurement

import java.util.Random

/** Allocated only by the measurement worker. Filling every byte forces every page resident. */
internal object MemoryMeasurementLoad {
    fun filledChunk(random: Random): ByteArray = ByteArray(MemoryMeasurementPolicy.CHUNK_BYTES).also {
        random.nextBytes(it)
    }
}
