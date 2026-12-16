package dev.fingertip.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.fingertip.AgentService
import dev.fingertip.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The view: it draws [MainViewModel.uiState] and opens other apps' screens, which only an Activity can do. */
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private lateinit var scanner: ActivityResultLauncher<ScanOptions>

    override fun onCreate(savedInstanceState: Bundle?) {
        // Every state draws a dark background behind the system bars, so their icons are always light.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        scanner = registerForActivityResult(ScanContract()) { result ->
            result.contents?.let(viewModel::onScanned) // Null when the user closed the scanner.
        }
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
            LaunchedEffect(state.screen) {
                if (state.screen == Screen.Connected && viewModel.takeNotificationAsk()) {
                    notificationAsk.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            MaterialTheme {
                MainScreen(
                    state = state,
                    onOpenTailscale = ::openTailscale,
                    onScan = ::scan,
                    onOpenAccessibility = ::openAccessibility,
                    onOpenAppInfo = {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                    },
                    onOpenKeepRunning = { openKeepRunning(state.device.ignoringBattery) },
                    onPause = viewModel::setPaused,
                    onUnpair = viewModel::unpair,
                    onActivityFilter = viewModel::setActivityFilter,
                    onClearActivity = viewModel::clearActivity,
                )
            }
        }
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

    private fun scan() {
        viewModel.startScan()
        scanner.launch(
            ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(getString(R.string.scan_prompt))
                .setBeepEnabled(false)
                .setOrientationLocked(false),
        )
    }

    // Stock Settings scrolls to and highlights the entry named by these extras; other builds, such as HyperOS, ignore them.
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

    private fun openKeepRunning(ignoringBattery: Boolean) {
        val appUri = Uri.fromParts("package", packageName, null)
        val autostart = Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        )
        lifecycleScope.launch {
            val hasAutostart = withContext(Dispatchers.IO) { autostart.resolveActivity(packageManager) != null }
            val page = if (hasAutostart) autostart else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri)
            // The user answers the battery dialog before the autostart page opens.
            val intents = buildList {
                add(page)
                if (!ignoringBattery) add(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, appUri))
            }
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) startActivities(intents.toTypedArray())
        }
    }

    private companion object {
        const val TAILSCALE_DOWNLOAD = "https://tailscale.com/download/android"
    }
}
