package app.aaps.core.utils

import app.aaps.core.data.model.HR

/**
 * Utilities for deduplicating heart rate data from multiple sources.
 *
 * When multiple sources (Wear-OS, Health Connect, Garmin) report heart rate data
 * for overlapping time windows, this utility selects data from the preferred source
 * to avoid double-counting.
 *
 * Priority order: Wear-OS > Health Connect > Garmin
 */
object HeartRateDedup {

    /** Device names used by each source. */
    object Devices {
        const val WEAR = "wear"
        const val HEALTH_CONNECT = "Health Connect"
        const val GARMIN = "Garmin"

        /** Priority (lower = higher priority). */
        val priority = mapOf(
            HEALTH_CONNECT to 1,
            WEAR to 2,
            GARMIN to 3
        )
    }

    /**
     * Filters heart rate readings to keep only one reading per timestamp/duration pair,
     * preferring the source with higher priority.
     *
     * @param readings Raw heart rate readings from database
     * @return Deduplicated list with priority applied
     */
    fun deduplicate(readings: List<HR>): List<HR> {
        if (readings.isEmpty()) return readings

        // Group by (timestamp, duration) - same time window
        val grouped = readings.groupBy { it.timestamp to it.duration }

        return grouped.map { (_, values) ->
            if (values.size == 1) {
                values.first()
            } else {
                // Multiple sources for same time window - pick highest priority
                values.minByOrNull { Devices.priority[it.device] ?: Int.MAX_VALUE }
                    ?: values.first()
            }
        }.sortedBy { it.timestamp }
    }

    /**
     * Filters readings to only include those from the specified device.
     *
     * @param readings Raw heart rate readings
     * @param device Device name (use Devices constants)
     * @return Filtered list
     */
    fun filterByDevice(readings: List<HR>, device: String): List<HR> =
        readings.filter { it.device == device }

    /**
     * Gets the effective device name for a reading, considering priority.
     * For display purposes - shows "Wear" instead of "wear", etc.
     */
    fun effectiveDevice(readings: List<HR>): String {
        if (readings.isEmpty()) return "none"

        // Find the reading with highest priority
        val best = readings.minByOrNull { Devices.priority[it.device] ?: Int.MAX_VALUE }
        return when (best?.device) {
            Devices.HEALTH_CONNECT -> "Health Connect"
            Devices.WEAR -> "Wear"
            Devices.GARMIN -> "Garmin"
            else -> best?.device ?: "unknown"
        }
    }
}