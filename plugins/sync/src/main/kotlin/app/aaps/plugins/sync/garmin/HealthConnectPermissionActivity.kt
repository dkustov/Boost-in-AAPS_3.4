package app.aaps.plugins.sync.garmin

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import app.aaps.core.ui.toast.ToastUtils
import app.aaps.plugins.sync.R

class HealthConnectPermissionActivity : Activity() {

    private val permissions = setOf(
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class)
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions()
    }

    private fun requestPermissions() {
        val availability = HealthConnectClient.getSdkStatus(this)
        if (availability != HealthConnectClient.SDK_AVAILABLE) {
            Log.w(TAG, "Health Connect not available: $availability")
            ToastUtils.warnToast(this, getString(R.string.health_connect_not_available))
            finish()
            return
        }

        val permissionRequest = PermissionController.createRequestPermissionResultContract()
        val intent = permissionRequest.createIntent(this, permissions)
        startActivityForResult(intent, HEALTH_CONNECT_PERMISSIONS_REQUEST_CODE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == HEALTH_CONNECT_PERMISSIONS_REQUEST_CODE) {
            if (resultCode == Activity.RESULT_OK) {
                Log.i(TAG, "Health Connect permissions granted")
                ToastUtils.infoToast(this, getString(R.string.health_connect_permission_granted))
            } else {
                Log.w(TAG, "Health Connect permissions denied")
                ToastUtils.warnToast(this, getString(R.string.health_connect_permission_not_granted))
            }
        }
        finish()
    }

    companion object {
        private const val TAG = "HealthConnectPermAct"
        private const val HEALTH_CONNECT_PERMISSIONS_REQUEST_CODE = 1001
    }
}