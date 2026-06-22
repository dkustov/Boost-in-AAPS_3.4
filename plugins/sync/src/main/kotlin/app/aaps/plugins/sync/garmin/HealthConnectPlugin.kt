package app.aaps.plugins.sync.garmin

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import app.aaps.core.data.model.HR
import app.aaps.core.data.model.SC
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.validators.preferences.AdaptiveSwitchPreference
import app.aaps.plugins.sync.R
import app.aaps.plugins.sync.garmin.keys.HealthConnectBooleanKey
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.kotlin.plusAssign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HealthConnectPlugin @Inject constructor(
    aapsLogger: AAPSLogger,
    rh: ResourceHelper,
    private val prefs: Preferences,
    private val aapsSchedulers: AapsSchedulers,
    private val context: Context,
    private val rxBus: RxBus,
    private val fabricPrivacy: FabricPrivacy,
    private val persistenceLayer: PersistenceLayer
) : PluginBaseWithPreferences(
    pluginDescription = PluginDescription()
        .mainType(PluginType.SYNC)
        .pluginIcon(app.aaps.core.objects.R.drawable.ic_watch)
        .pluginName(R.string.health_connect)
        .shortName(R.string.health_connect)
        .preferencesId(PluginDescription.PREFERENCE_SCREEN)
        .description(R.string.health_connect_description),
    ownPreferences = listOf(HealthConnectBooleanKey::class.java),
    aapsLogger, rh, prefs
) {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val disposable = CompositeDisposable()

    private var healthConnectClient: HealthConnectClient? = null

    private val permissions = setOf(
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class)
    )

    override fun onStart() {
        super.onStart()
        if (prefs.get(HealthConnectBooleanKey.HealthConnectEnabled)) {
            initializeHealthConnect()
            startPeriodicSync()
        }
    }

    override fun onStop() {
        super.onStop()
        disposable.clear()
        healthConnectClient = null
    }

    private fun initializeHealthConnect() {
        val availability = HealthConnectClient.getSdkStatus(context)
        aapsLogger.warn(LTag.HEALTH_CONNECT, "Health Connect SDK status: $availability (SDK_AVAILABLE=${HealthConnectClient.SDK_AVAILABLE})")
        if (availability != HealthConnectClient.SDK_AVAILABLE) {
            aapsLogger.warn(LTag.HEALTH_CONNECT, "Health Connect not available, returning")
            return
        }

        try {
            healthConnectClient = HealthConnectClient.getOrCreate(context)
        } catch (e: Exception) {
            aapsLogger.error(LTag.HEALTH_CONNECT, "Error creating Health Connect client", e)
            return
        }

        // Check if permissions are granted
        scope.launch {
            if (!checkPermissions()) {
                aapsLogger.warn(LTag.HEALTH_CONNECT, "Health Connect permissions not granted, requesting...")
                // Launch permission request activity
                val intent = Intent(context, HealthConnectPermissionActivity::class.java)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return@launch
            }
            aapsLogger.info(LTag.HEALTH_CONNECT, "Health Connect client initialized")
        }
    }

    private suspend fun checkPermissions(): Boolean {
        val client = healthConnectClient ?: run {
            aapsLogger.error(LTag.HEALTH_CONNECT, "checkPermissions: client is null")
            return false
        }
        return try {
            val granted = client.permissionController.getGrantedPermissions()
            aapsLogger.warn(LTag.HEALTH_CONNECT, "Granted permissions: $granted, required: $permissions")
            permissions.all { it in granted }
        } catch (e: Exception) {
            aapsLogger.error(LTag.HEALTH_CONNECT, "Error checking permissions", e)
            false
        }
    }

    private fun startPeriodicSync() {
        // Schedule periodic sync every 1 minute when enabled (same frequency as Wear)
        disposable += aapsSchedulers.io.schedulePeriodicallyDirect(
            ::syncData,
            0, 60 * 1000L, // 1 minute
            java.util.concurrent.TimeUnit.MILLISECONDS
        )
    }

    private fun syncData() {
        if (!prefs.get(HealthConnectBooleanKey.HealthConnectEnabled)) return
        if (healthConnectClient == null) {
            initializeHealthConnect()
            if (healthConnectClient == null) return
        }

        scope.launch {
            try {
                syncHeartRate()
                syncSteps()
            } catch (e: Exception) {
                aapsLogger.error(LTag.HEALTH_CONNECT, "Error syncing data", e)
            }
        }
    }

    private suspend fun syncHeartRate() {
        if (!prefs.get(HealthConnectBooleanKey.HealthConnectHeartRate)) return
        if (healthConnectClient == null) return

        val now = System.currentTimeMillis()
        val startTime = now - (60 * 1000L) // Last 1 minute (same as Wear)

        val request = ReadRecordsRequest(
            recordType = HeartRateRecord::class,
            timeRangeFilter = TimeRangeFilter.between(
                Instant.ofEpochMilli(startTime),
                Instant.ofEpochMilli(now)
            )
        )

        val response = healthConnectClient?.readRecords(request) ?: return

        for (record in response.records) {
            val samples = record.samples
            if (samples.isNotEmpty()) {
                // Use the average heart rate from samples
                val avgBpm = samples.map { it.beatsPerMinute }.average()
                if (avgBpm > 0) {
                    val hr = HR(
                        timestamp = record.startTime.toEpochMilli(),
                        duration = record.endTime.toEpochMilli() - record.startTime.toEpochMilli(),
                        beatsPerMinute = avgBpm,
                        device = "Health Connect"
                    )
                    disposable += persistenceLayer.insertOrUpdateHeartRate(hr).subscribe()
                    aapsLogger.debug(LTag.HEALTH_CONNECT, "Stored heart rate: $avgBpm bpm")
                }
            }
        }
    }

    private suspend fun syncSteps() {
        if (!prefs.get(HealthConnectBooleanKey.HealthConnectSteps)) return
        if (healthConnectClient == null) return

        val now = System.currentTimeMillis()
        val startTime = now - (60 * 1000L) // Last 1 minute (same as Wear)

        val request = ReadRecordsRequest(
            recordType = StepsRecord::class,
            timeRangeFilter = TimeRangeFilter.between(
                Instant.ofEpochMilli(startTime),
                Instant.ofEpochMilli(now)
            )
        )

        val response = healthConnectClient?.readRecords(request) ?: return

        for (record in response.records) {
            val steps = record.count
            if (steps > 0) {
                val sc = SC(
                    timestamp = record.startTime.toEpochMilli(),
                    duration = record.endTime.toEpochMilli() - record.startTime.toEpochMilli(),
                    steps5min = steps.toInt(),
                    steps10min = steps.toInt(),
                    steps15min = steps.toInt(),
                    steps30min = steps.toInt(),
                    steps60min = steps.toInt(),
                    steps180min = steps.toInt(),
                    device = "Health Connect"
                )
                disposable += persistenceLayer.insertOrUpdateStepsCount(sc).subscribe()
                aapsLogger.debug(LTag.HEALTH_CONNECT, "Stored steps: $steps")
            }
        }
    }

    private fun Instant.toEpochMilli(): Long {
        return this.toEpochMilli()
    }

    override fun addPreferenceScreen(preferenceManager: PreferenceManager, parent: PreferenceScreen, context: Context, requiredKey: String?) {
        if (requiredKey != null) return
        val category = PreferenceCategory(context)
        parent.addPreference(category)
        category.apply {
            key = "health_connect_settings"
            title = rh.gs(R.string.health_connect)
            initialExpandedChildrenCount = 0
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = HealthConnectBooleanKey.HealthConnectEnabled, summary = R.string.health_connect_description, title = R.string.health_connect))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = HealthConnectBooleanKey.HealthConnectHeartRate, title = R.string.health_connect_heart_rate))
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = HealthConnectBooleanKey.HealthConnectSteps, title = R.string.health_connect_steps))
        }
    }
}