package dev.fingertip.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dev.fingertip.AgentService
import dev.fingertip.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The view: it draws [MainViewModel.uiState] and opens other apps' screens, which only an Activity can do. */
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Every state draws a dark background behind the system bars, so their icons are always light.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // Either answer is final: the notification checks the permission each time it shows.
        val notificationAsk = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
        // Keep the launch screen until the app knows which screen to show.
        val root = window.decorView
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (viewModel.uiState.value == null) return false
                root.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
        setContent {
            val state = viewModel.uiState.collectAsState().value ?: return@setContent
            // The first time the phone is ready for an agent, the notification has a use the user can see.
            LaunchedEffect(state.screen, state.showConnectionGuide) {
                if (!state.showConnectionGuide && state.screen == Screen.Connected && viewModel.takeNotificationAsk()) {
                    notificationAsk.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            MaterialTheme {
                MainScreen(
                    state = state,
                    onOpenTailscale = ::openTailscale,
                    onOpenAccessibility = ::openAccessibility,
                    onOpenAppInfo = { startActivity(appInfo(packageName)) },
                    onOpenSetting = { openSetting(it, state.device) },
                    onGuideSeen = viewModel::markGuideSeen,
                    onPause = viewModel::setPaused,
                    onActivityFilter = viewModel::setActivityFilter,
                    onClearActivity = viewModel::clearActivity,
                )
            }
        }
    }

    override fun onStop() {
        dev.fingertip.mcp.DirectMcp.active.value?.auth?.close()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshDevice()
    }

    private fun openTailscale() {
        lifecycleScope.launch {
            val intent = withContext(Dispatchers.IO) {
                packageManager.getLaunchIntentForPackage(MainViewModel.TAILSCALE_PACKAGE)?.let { return@withContext it }
                val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${MainViewModel.TAILSCALE_PACKAGE}"))
                if (store.resolveActivity(packageManager) != null) store else Intent(Intent.ACTION_VIEW, Uri.parse(TAILSCALE_DOWNLOAD))
            }
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) startActivity(intent)
        }
    }

    private fun openAccessibility() {
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.privacy_title)
            .setMessage(R.string.privacy_notice)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.privacy_continue) { _, _ -> showAccessibilitySettings() }
            .show()
    }

    private fun showAccessibilitySettings() {
        val key = ComponentName(this, AgentService::class.java).flattenToString()
        startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", key)
                .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) }),
        )
    }

    private fun openSetting(setting: ConnectionSetting, device: DeviceChecks) {
        val target = if (setting == ConnectionSetting.TailscaleBattery) MainViewModel.TAILSCALE_PACKAGE else packageName
        val intent = when (setting) {
            ConnectionSetting.Tailscale -> return openTailscale()
            ConnectionSetting.Accessibility -> return openAccessibility()
            ConnectionSetting.Language -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
                Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", packageName, null))
            }
            ConnectionSetting.TailscaleBattery -> {
                if (device.tailscale == Tailscale.Missing) return openTailscale()
                device.batteryPage(target)
            }
            ConnectionSetting.FingertipBattery -> device.batteryPage(target)
            ConnectionSetting.Autostart -> Intent("miui.intent.action.OP_AUTO_START").setPackage(XIAOMI_SECURITY)
            ConnectionSetting.BackgroundWindows -> Intent("miui.intent.action.APP_PERM_EDITOR")
                .setPackage(XIAOMI_SECURITY)
                .putExtra("extra_pkgname", packageName)
        }
        try {
            startActivity(intent)
        } catch (error: ActivityNotFoundException) {
            Log.w("Fingertip", "No page for $setting. Opening App info.", error)
            startActivity(appInfo(target))
        } catch (error: SecurityException) {
            Log.w("Fingertip", "Access denied for $setting. Opening App info.", error)
            startActivity(appInfo(target))
        }
    }

    private companion object {
        const val TAILSCALE_DOWNLOAD = "https://tailscale.com/download/android"
    }
}
