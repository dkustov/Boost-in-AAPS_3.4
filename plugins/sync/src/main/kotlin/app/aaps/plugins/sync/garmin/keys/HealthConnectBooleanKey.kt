package app.aaps.plugins.sync.garmin.keys

import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.PreferencesBuilder
import app.aaps.core.keys.StringKey
import app.aaps.plugins.sync.R

enum class HealthConnectBooleanKey(override val builder: PreferencesBuilder) : BooleanKey {

    HealthConnectEnabled(builder = PreferencesBuilder {
        title = R.string.health_connect
        summary = R.string.health_connect_description
    }.turnOnToStart()),

    HealthConnectHeartRate(builder = PreferencesBuilder {
        title = R.string.health_connect_heart_rate
    }.dependency(HealthConnectEnabled.key)),

    HealthConnectSteps(builder = PreferencesBuilder {
        title = R.string.health_connect_steps
    }.dependency(HealthConnectEnabled.key));

}