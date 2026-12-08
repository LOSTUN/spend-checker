package com.spendchecker.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.spendchecker.app.ui.PermissionScreen
import com.spendchecker.app.ui.SpendTheme
import com.spendchecker.app.ui.TransactionsScreen
import com.spendchecker.app.work.InboxScanWorker
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private var granted by mutableStateOf(false)
    private var askedOnce by mutableStateOf(false)

    private val requestSms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        askedOnce = true
        refreshPermission()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        refreshPermission()
        setContent {
            SpendTheme {
                if (granted) {
                    TransactionsScreen()
                } else {
                    PermissionScreen(
                        // If the system refused without showing a dialog, the APK is under Android's
                        // "restricted settings" (sideloaded) — show the manual guide instead.
                        showRestrictedGuide = askedOnce && !shouldShowRequestPermissionRationale(Manifest.permission.READ_SMS),
                        onGrant = { requestSms.launch(SMS_PERMISSIONS) },
                        onOpenSettings = {
                            startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                            )
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermission()
    }

    private fun refreshPermission() {
        val now = SMS_PERMISSIONS.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
        if (now) InboxScanWorker.enqueue(this)
        granted = now
    }

    private companion object {
        val SMS_PERMISSIONS = arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
    }
}
