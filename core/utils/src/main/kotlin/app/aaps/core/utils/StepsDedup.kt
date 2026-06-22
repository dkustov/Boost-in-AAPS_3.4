package app.aaps.core.utils

import app.aaps.core.data.model.SC

/**
 * Utilities for deduplicating steps count data from multiple sources.
 *
 * When multiple sources (Wear-OS, Health Connect, Garmin) report steps data
 * for overlapping time windows, this utility selects data from the preferred source
 * to avoid double-counting.
 *
 * Priority order: Wear-OS > Health Connect > Garmin
 */
object StepsDedup {

    /** Device names used by each source. */
    object Devices {
        // Wear device names vary by manufacturer/model (e.g., "Samsung Galaxy Watch 5")
        // Health Connect is consistent
        const val WEAR_PREFIX = "wear"  // used as prefix check for watch devices
        const val HEALTH_CONNECT = "Health Connect"
        const val GARMIN = "Garmin"

        /** Priority (lower = higher priority). */
        fun priority(device: String?): Int = when {
            device == null -> Int.MAX_VALUE
            device.equals(HEALTH_CONNECT, ignoreCase = true) -> 1  // Health Connect first
            device.startsWith(WEAR_PREFIX, ignoreCase = true) -> 2  // Wear second
            device.equals(GARMIN, ignoreCase = true) -> 3
            else -> Int.MAX_VALUE  // Unknown source - lowest priority
        }
    }

    /**
     * Filters steps count readings to keep only one reading per timestamp/duration pair,
     * preferring the source with higher priority.
     *
     * @param readings Raw steps count readings from database
     * @return Deduplicated list with priority applied
     */
    fun deduplicate(readings: List<SC>): List<SC> {
        if (readings.isEmpty()) return readings

        // Group by (timestamp, duration) - same time window
        val grouped = readings.groupBy { it.timestamp to it.duration }

        return grouped.map { (_, values) ->
            if (values.size == 1) {
                values.first()
            } else {
                // Multiple sources for same time window - pick highest priority
                values.minByOrNull { Devices.priority(it.device) }
                    ?: values.first()
            }
        }.sortedBy { it.timestamp }
    }

    /**
     * Filters readings to only include those from the specified device.
     *
     * @param readings Raw steps count readings
     * @param device Device name (use Devices constants)
     * @return Filtered list
     */
    fun filterByDevice(readings: List<SC>, device: String): List<SC> =
        readings.filter { it.device == device }

    /**
     * Gets the effective device name for a reading, considering priority.
     * For display purposes.
     */
    fun effectiveDevice(readings: List<SC>): String {
        if (readings.isEmpty()) return "none"

        val best = readings.minByOrNull { Devices.priority(it.device) }
        return when {
            best?.device?.equals(Devices.HEALTH_CONNECT, ignoreCase = true) == true -> "Health Connect"
            best?.device?.startsWith(Devices.WEAR_PREFIX, ignoreCase = true) == true -> "Wear"
            best?.device?.equals(Devices.GARMIN, ignoreCase = true) == true -> "Garmin"
            else -> best?.device ?: "unknown"
        }
    }
}