package com.tideengine.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.tideengine.mobile.bridge.GameManagerActivity
import com.tideengine.mobile.ui.TideApp
import com.tideengine.mobile.ui.components.TideOverlayHost
import com.tideengine.mobile.ui.components.TideTheme
import com.tideengine.mobile.ui.connect.ServerGate
import com.tideengine.mobile.ui.update.UpdateGate

class MainActivity : ComponentActivity() {

    // Android 13+ 前台服务通知需要运行时授权，否则保活通知不会展示在通知栏。
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        val application = application as TideApplication
        val hotUpdate = application.hotUpdate
        setContent {
            TideTheme {
                TideOverlayHost {
                    val connectState by application.serverConnect.state.collectAsState()
                    val restricted by application.serverConnect.discoveryRestricted.collectAsState()

                    // 地址就绪前不能放行业务请求，否则兜底地址的 401 会清除有效登录态。
                    ServerGate(
                        state = connectState,
                        restrictedMode = restricted,
                        onRestrictedModeChange = { application.serverConnect.setDiscoveryRestricted(it) },
                        onRetry = { application.serverConnect.retry() },
                        onManualConnect = { application.serverConnect.connectManually(it) },
                    ) {
                        val status by hotUpdate.updateManager.statusFlow.collectAsState()
                        UpdateGate(
                            status = status,
                            onCheck = { hotUpdate.launchCheck(manual = true) },
                            onDownload = { hotUpdate.launchDownload() },
                            onInstall = { hotUpdate.updateManager.install() },
                            onDismiss = { hotUpdate.updateManager.dismiss() },
                            onRetry = { hotUpdate.launchRetry() },
                        ) {
                            TideApp(onOpenManager = { GameManagerActivity.start(this, it) })
                        }
                    }
                }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
