package app.aaps.database.transactions

import app.aaps.database.entities.HeartRate

class InsertOrUpdateHeartRateTransaction(private val heartRate: HeartRate) :
    Transaction<InsertOrUpdateHeartRateTransaction.TransactionResult>() {

    companion object {
        // Priority: higher index = lower priority
        private val devicePriority = listOf("wear", "Health Connect", "Garmin")

        fun getDevicePriority(device: String): Int {
            return devicePriority.indexOf(device).let { if (it == -1) devicePriority.size else it }
        }
    }

    override fun run(): TransactionResult {
        // First check by id if provided
        val existingById = if (heartRate.id == 0L) null else database.heartRateDao.findById(heartRate.id)

        if (existingById != null) {
            // Update existing by id
            database.heartRateDao.updateExistingEntry(heartRate)
            return TransactionResult(emptyList(), listOf(heartRate))
        }

        // Check for duplicate by timestamp+duration
        val existing = database.heartRateDao.findByTimestampAndDuration(heartRate.timestamp, heartRate.duration)

        return if (existing == null) {
            // No duplicate, insert new
            database.heartRateDao.insertNewEntry(heartRate).let {
                TransactionResult(listOf(heartRate), emptyList())
            }
        } else {
            // Duplicate found - check priority
            val existingPriority = getDevicePriority(existing.device)
            val newPriority = getDevicePriority(heartRate.device)

            if (newPriority < existingPriority) {
                // New device has higher priority, replace existing
                database.heartRateDao.deleteById(existing.id)
                database.heartRateDao.insertNewEntry(heartRate.copy(id = 0))
                TransactionResult(listOf(heartRate), listOf(existing))
            } else {
                // Existing device has higher or equal priority, keep existing
                TransactionResult(emptyList(), emptyList())
            }
        }
    }

    data class TransactionResult(val inserted: List<HeartRate>, val updated: List<HeartRate>)
}