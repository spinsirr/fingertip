package dev.fingertip.ui

import android.Manifest
import dev.fingertip.mcp.DirectMcp
import dev.fingertip.mcp.TrustedComputers
import android.app.Application
import dev.fingertip.data.AgentState
import dev.fingertip.data.commitAsync
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface

enum class Tailscale { Missing, Off, On }

/** Which screen the app shows. Each one has its own colors. */
enum class Screen { Setup, Connected, Paused }

/** Facts about this phone that the app reads again each time the user comes back to it. */
data class DeviceChecks(
    val ignoringBattery: Boolean,
    val tailscale: Tailscale,
    val tailscaleIgnoringBattery: Boolean = false,
    val xiaomi: Boolean = false,
)

data class MainUiState(
    val version: String,
    val sideloaded: Boolean,
    val device: DeviceChecks,
    val serviceRunning: Boolean,
    val paused: Boolean,
    val controller: String?,
    val activity: ActivityUiState,
    val directPeer: String? = null,
    val showConnectionGuide: Boolean = false,
) {
    val screen: Screen
        get() = when {
            !serviceRunning || directPeer == null -> Screen.Setup
            paused -> Screen.Paused
            else -> Screen.Connected
        }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val prompts by lazy { app.getSharedPreferences(PROMPTS, Context.MODE_PRIVATE) }
    private val guideSeen = MutableStateFlow(false)
    private val device = MutableStateFlow<DeviceChecks?>(null)
    private var refresh: Job? = null

    private val labels = Labels(application)

    private val activityFilter = MutableStateFlow(ActivityFilter.All)

    val uiState: StateFlow<MainUiState?> = flow {
        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
        val sideloaded = app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName !in APP_STORES
        guideSeen.value = prompts.getBoolean(KEY_GUIDE_SEEN, false)
        AgentState.awaitReady()
        val activity = combine(AgentState.activity.actions, activityFilter) { actions, filter ->
            ActivityGrouping.build(actions, filter, labels::app, labels::agent)
        }.flowOn(Dispatchers.Default).onStart { emit(ActivityUiState.Empty) }
        val connection = combine(AgentState.serviceRunning, DirectMcp.active, TrustedComputers.devices) { running, active, devices ->
            val peer = when {
                active?.auth == null -> active?.peer
                devices.isEmpty() -> null
                devices.size == 1 -> devices.first().name
                else -> active.peer
            }
            running to peer
        }
        val checks = combine(device.filterNotNull(), guideSeen) { device, seen -> device to seen }
        emitAll(combine(
            connection, AgentState.paused, AgentState.control.working, activity, checks,
        ) { (running, peer), paused, controller, activity, (device, seen) ->
            MainUiState(
                version, sideloaded, device, running, paused,
                controller?.let { labels.agent(it.action.agent) }, activity, peer,
                showConnectionGuide = !seen,
            )
        })
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setActivityFilter(filter: ActivityFilter) {
        activityFilter.value = filter
    }

    fun clearActivity() = AgentState.clearActivity()

    fun refreshDevice() {
        refresh?.cancel()
        refresh = viewModelScope.launch {
            device.value = withContext(Dispatchers.IO) { readDevice() }
        }
    }

    fun setPaused(paused: Boolean) {
        AgentState.setPaused(paused)
    }

    fun markGuideSeen() {
        if (guideSeen.compareAndSet(false, true)) prompts.commitAsync { putBoolean(KEY_GUIDE_SEEN, true) }
    }

    /**
     * True only the first time the app may ask to show notifications. The app asks once: after a "no" it
     * does not ask again, and everything except the notification still works.
     */
    suspend fun takeNotificationAsk(): Boolean = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@withContext false
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return@withContext false
        if (prompts.getBoolean(KEY_ASKED_NOTIFICATIONS, false)) return@withContext false
        check(prompts.edit().putBoolean(KEY_ASKED_NOTIFICATIONS, true).commit()) { "could not write prompt flag to storage" }
        true
    }

    private fun readDevice(): DeviceChecks {
        val power = app.getSystemService(PowerManager::class.java)
        val tailscale = readTailscale()
        return DeviceChecks(
            ignoringBattery = power.isIgnoringBatteryOptimizations(app.packageName),
            tailscale = tailscale,
            tailscaleIgnoringBattery = tailscale != Tailscale.Missing && power.isIgnoringBatteryOptimizations(TAILSCALE_PACKAGE),
            xiaomi = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true),
        )
    }

    private fun readTailscale(): Tailscale {
        val installed = try {
            app.packageManager.getPackageInfo(TAILSCALE_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false // Not installed is an answer here, not an error.
        }
        if (!installed) return Tailscale.Missing
        // Tailscale gives each device an address in 100.64.0.0/10 while it is connected.
        val up = NetworkInterface.getNetworkInterfaces().toList().any { nic ->
            nic.isUp && nic.inetAddresses.toList().any { addr ->
                addr is Inet4Address && addr.address[0].toInt() == 100 && (addr.address[1].toInt() and 0xC0) == 0x40
            }
        }
        return if (up) Tailscale.On else Tailscale.Off
    }

    companion object {
        private const val PROMPTS = "prompts"
        private const val KEY_GUIDE_SEEN = "connectionGuideSeen"
        private const val KEY_ASKED_NOTIFICATIONS = "askedNotifications"
        // Installs from these stores are not restricted. Xiaomi's own store is com.xiaomi.market.
        private val APP_STORES = setOf("com.android.vending", "com.xiaomi.market")
        const val TAILSCALE_PACKAGE = "com.tailscale.ipn"
    }
}
