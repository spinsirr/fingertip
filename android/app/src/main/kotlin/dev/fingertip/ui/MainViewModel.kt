package dev.fingertip.ui

import android.Manifest
import android.app.Application
import dev.fingertip.data.AgentState
import dev.fingertip.data.ConnectionStatus
import dev.fingertip.data.Pairing
import dev.fingertip.data.PairingClient
import dev.fingertip.data.PairingFailure
import dev.fingertip.data.PairingStatus
import dev.fingertip.data.Protocol
import dev.fingertip.data.ProtocolException
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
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
enum class Screen { Setup, ServiceOff, Rejected, Waiting, Connected, Paused }

/** Facts about this phone that the app reads again each time the user comes back to it. */
data class DeviceChecks(val ignoringBattery: Boolean, val tailscale: Tailscale)

data class MainUiState(
    val version: String,
    val sideloaded: Boolean,
    val device: DeviceChecks,
    val pairings: List<Pairing>,
    val pairingStatus: PairingStatus,
    val connections: Map<String, ConnectionStatus>,
    val serviceRunning: Boolean,
    val serviceWasOn: Boolean,
    val paused: Boolean,
    val controller: String?,
    val controllerUrl: String?,
    val activity: ActivityUiState,
) {
    val failure: PairingFailure? get() = (pairingStatus as? PairingStatus.Failed)?.reason
    val pairingNow: Boolean get() = pairingStatus is PairingStatus.InProgress
    val connected = pairings.filter { connections[it.url] == ConnectionStatus.Ready }
    val computer = connected.find { it.url == controllerUrl } ?: connected.singleOrNull()

    fun label(pairing: Pairing): String =
        if (pairings.any { it.url != pairing.url && it.serverName == pairing.serverName }) {
            "${pairing.serverName} (${pairing.url.substringAfter("://").substringBefore('/')})"
        } else pairing.serverName

    val screen: Screen
        get() = when {
            pairings.isEmpty() || (!serviceRunning && !serviceWasOn) -> Screen.Setup
            !serviceRunning -> Screen.ServiceOff
            connected.isNotEmpty() -> if (paused) Screen.Paused else Screen.Connected
            pairings.all { connections[it.url] == ConnectionStatus.Rejected } -> Screen.Rejected
            else -> Screen.Waiting
        }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val pairingClient = viewModelScope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
        AgentState.awaitReady()
        PairingClient(app)
    }
    private val device = MutableStateFlow<DeviceChecks?>(null)
    private var refresh: Job? = null

    private val link = combine(
        AgentState.pairings, AgentState.pairingStatus, AgentState.connections, AgentState.serviceRunning, AgentState.serviceWasOn,
    ) { pairings, pairingStatus, connections, running, wasOn -> Link(pairings, pairingStatus, connections, running, wasOn) }

    private val labels = Labels(application)

    private val activityFilter = MutableStateFlow(ActivityFilter.All)

    val uiState: StateFlow<MainUiState?> = flow {
        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
        val sideloaded = app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName !in APP_STORES
        AgentState.awaitReady()
        val activity = combine(AgentState.activity.actions, activityFilter) { actions, filter ->
            ActivityGrouping.build(actions, filter, labels::app, labels::agent)
        }.flowOn(Dispatchers.Default).onStart { emit(ActivityUiState.Empty) }
        emitAll(combine(
            link, AgentState.paused, AgentState.control.working, activity, device.filterNotNull(),
        ) { link, paused, controller, activity, device ->
            MainUiState(
                version, sideloaded, device,
                link.pairings, link.pairingStatus, link.connections, link.serviceRunning, link.serviceWasOn,
                paused, controller?.let { labels.agent(it.action.agent) }, controller?.url, activity,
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

    fun startScan() {
        pairingClient.start()
        AgentState.pairingStatus.value = PairingStatus.Idle
    }

    fun onScanned(text: String) {
        viewModelScope.launch {
            try {
                val payload = Protocol.parseQr(text)
                pairingClient.await().pair(payload)
            } catch (e: ProtocolException) {
                Log.w(TAG, "scanned code is not a pairing code: ${e.message}")
                AgentState.pairingStatus.value = PairingStatus.Failed(PairingFailure.Other)
            }
        }
    }

    fun setPaused(paused: Boolean) {
        AgentState.setPaused(paused)
    }

    fun unpair(url: String) = AgentState.clearPairing(url)

    /**
     * True only the first time the app may ask to show notifications. The app asks once: after a "no" it
     * does not ask again, and everything except the notification still works.
     */
    suspend fun takeNotificationAsk(): Boolean = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@withContext false
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return@withContext false
        // Unpairing clears the pairing file. The prompt flag must survive it.
        val prompts = app.getSharedPreferences(PROMPTS, Context.MODE_PRIVATE)
        if (prompts.getBoolean(KEY_ASKED_NOTIFICATIONS, false)) return@withContext false
        check(prompts.edit().putBoolean(KEY_ASKED_NOTIFICATIONS, true).commit()) { "could not write prompt flag to storage" }
        true
    }

    private fun readDevice() = DeviceChecks(
        ignoringBattery = app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName),
        tailscale = readTailscale(),
    )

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

    private data class Link(
        val pairings: List<Pairing>,
        val pairingStatus: PairingStatus,
        val connections: Map<String, ConnectionStatus>,
        val serviceRunning: Boolean,
        val serviceWasOn: Boolean,
    )

    companion object {
        private const val TAG = "MainViewModel"
        private const val PROMPTS = "prompts"
        private const val KEY_ASKED_NOTIFICATIONS = "askedNotifications"
        // Installs from these stores are not restricted. Xiaomi's own store is com.xiaomi.market.
        private val APP_STORES = setOf("com.android.vending", "com.xiaomi.market")
        const val TAILSCALE_PACKAGE = "com.tailscale.ipn"
    }
}
