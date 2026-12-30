package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.audio.AutomaticMemoryPolicy
import java.time.LocalDate

/** Only daily capacity extrema are stored; no audio or per-minute observations leave the device. */
internal class AutomaticCapacityHistory(private val storage: Storage) {
    interface Storage {
        fun read(): String?
        fun write(value: String)
    }

    data class DailyRange(val day: LocalDate, val minimum: Int, val maximum: Int)

    /** Returns true only when today's minimum or maximum changed. */
    @Synchronized fun record(day: LocalDate, minutes: Int): Boolean {
        if (minutes < AutomaticMemoryPolicy.MIN_MINUTES) return false
        val retained = recent(day).associateBy { it.day }.toMutableMap()
        val previous = retained[day]
        val next = if (previous == null) DailyRange(day, minutes, minutes) else
            DailyRange(day, minOf(previous.minimum, minutes), maxOf(previous.maximum, minutes))
        if (previous == next) return false
        retained[day] = next
        storage.write(retained.values.sortedBy { it.day }.joinToString(";") {
            "${it.day},${it.minimum},${it.maximum}"
        })
        return true
    }

    @Synchronized fun range(day: LocalDate): Pair<Int, Int>? = recent(day).takeIf { it.isNotEmpty() }
        ?.let { ranges -> ranges.minOf { it.minimum } to ranges.maxOf { it.maximum } }

    @Synchronized fun hasData(day: LocalDate): Boolean = recent(day).isNotEmpty()

    @Synchronized fun diagnosticLine(day: LocalDate): String {
        val values = recent(day).sortedBy { it.day }.joinToString("; ") {
            "${it.day}=${it.minimum}..${it.maximum} min"
        }
        return "Automatic memory daily capacity (last 7 days): ${values.ifEmpty { "none" }}"
    }

    private fun recent(day: LocalDate): List<DailyRange> {
        val first = day.minusDays(6)
        return storage.read().orEmpty().take(2_048).split(';').mapNotNull { entry ->
            val fields = entry.split(',')
            if (fields.size != 3) return@mapNotNull null
            val date = runCatching { LocalDate.parse(fields[0]) }.getOrNull() ?: return@mapNotNull null
            val low = fields[1].toIntOrNull() ?: return@mapNotNull null
            val high = fields[2].toIntOrNull() ?: return@mapNotNull null
            if (date < first || date > day || low < AutomaticMemoryPolicy.MIN_MINUTES || high < low)
                return@mapNotNull null
            DailyRange(date, low, high)
        }.groupBy { it.day }.map { (date, entries) ->
            DailyRange(date, entries.minOf { it.minimum }, entries.maxOf { it.maximum })
        }
    }
}
