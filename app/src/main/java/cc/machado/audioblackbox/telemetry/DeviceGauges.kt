package cc.machado.audioblackbox.telemetry

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment

/**
 * One reading of the phone for the cockpit's gauge strip. A null field means the system did not
 * report it, and the strip shows "--": never a made-up value (AGENTS.md §5).
 */
data class DeviceGauges(
    val usedHeapBytes: Long? = null,
    val maxHeapBytes: Long? = null,
    val batteryPercent: Int? = null,
    /** Really charging (or full), not merely plugged in: a weak port can still drain the battery. */
    val isCharging: Boolean = false,
    val batteryCelsius: Int? = null,
    val freeStorageBytes: Long? = null,
    val totalStorageBytes: Long? = null,
) {
    companion object {
        /** Needs no permission. Touches the disk and the battery service: call it off the main thread. */
        fun read(context: Context): DeviceGauges {
            // Sticky broadcast: returns the last one without registering anything.
            val battery = runCatching {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
            // Recordings go to shared storage through MediaStore, so that volume is the one that fills.
            val storage = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
            val total = storage?.totalSpace?.takeIf { it > 0L }
            val runtime = Runtime.getRuntime()
            return DeviceGauges(
                usedHeapBytes = runtime.totalMemory() - runtime.freeMemory(),
                maxHeapBytes = runtime.maxMemory(),
                batteryPercent = batteryPercent(
                    battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1,
                    battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1,
                ),
                isCharging = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) in CHARGING_STATES,
                batteryCelsius = batteryCelsius(
                    battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE,
                ),
                freeStorageBytes = total?.let { storage.usableSpace },
                totalStorageBytes = total,
            )
        }

        private val CHARGING_STATES = setOf(BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL)

        internal fun batteryPercent(level: Int, scale: Int): Int? =
            if (level < 0 || scale <= 0) null else (level * 100 / scale).coerceIn(0, 100)

        /** Android reports tenths of a degree. */
        internal fun batteryCelsius(tenths: Int): Int? =
            if (tenths == Int.MIN_VALUE) null else Math.round(tenths / 10f)
    }
}
