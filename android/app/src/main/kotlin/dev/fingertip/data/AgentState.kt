package dev.fingertip.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

// A later change must not reach disk before an earlier one. Writes outlive the screen and service.
private val storage = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

internal fun SharedPreferences.commitAsync(change: SharedPreferences.Editor.() -> Unit) = storage.launch {
    check(edit().apply(change).commit()) { "could not save preferences" }
}

sealed interface ConnectionStatus {
    data object Idle : ConnectionStatus
    data object Connecting : ConnectionStatus
    data object Unverified : ConnectionStatus
    data object Ready : ConnectionStatus
    /** The Mac closed with 4401: the stored pairing is no longer valid. */
    data object Rejected : ConnectionStatus
}

enum class PairingFailure { BadToken, Unreachable, Tailnet, Other }

sealed interface PairingStatus {
    data object Idle : PairingStatus
    data class InProgress(val serverName: String) : PairingStatus
    data class Failed(val reason: PairingFailure) : PairingStatus
}

/** Process-wide state shared by [MainActivity] and [AgentService]. */
object AgentState {
    private const val PREFS = "pairing"
    private const val KEY_PAIRINGS = "pairings"
    private const val KEY_URL = "url"
    private const val KEY_DEVICE_ID = "deviceId"
    private const val KEY_DEVICE_SECRET = "deviceSecret"
    private const val KEY_SERVER_NAME = "serverName"
    private const val KEY_DNS_NAME = "dnsName"
    private const val KEY_SERVICE_WAS_ON = "serviceWasOn"

    private lateinit var prefs: SharedPreferences

    private lateinit var ready: Deferred<Unit>
    lateinit var activity: ActivityRepository
        private set

    private val _pairings = MutableStateFlow<List<Pairing>>(emptyList())
    val pairings = _pairings.asStateFlow()
    private val _connections = MutableStateFlow<Map<String, ConnectionStatus>>(emptyMap())
    val connections = _connections.asStateFlow()
    val pairingStatus = MutableStateFlow<PairingStatus>(PairingStatus.Idle)
    val serviceRunning = MutableStateFlow(false)

    /** True once the accessibility service ran while paired, so the screen can tell "never turned on" from "turned off". */
    val serviceWasOn = MutableStateFlow(false)
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val control = PhoneControl(main)
    val paused = control.paused

    fun setPaused(paused: Boolean) = control.setPaused(paused)

    fun init(context: Context) {
        ready = storage.async {
            BlockedApps.init(context)
            activity = ActivityRepository(ActivityDatabase.open(context).actions())
            restorePairings(context)
        }
        storage.launch {
            awaitReady()
            activity.prune()
        }
    }

    suspend fun awaitReady() = ready.await()

    private fun restorePairings(context: Context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        serviceWasOn.value = prefs.getBoolean(KEY_SERVICE_WAS_ON, false)
        val saved = prefs.getString(KEY_PAIRINGS, null)
        val restored = if (saved != null) {
            val records = JSONArray(saved)
            List(records.length()) { i ->
                val item = records.getJSONObject(i)
                Pairing(
                    item.getString(KEY_URL), item.getString(KEY_DEVICE_ID),
                    item.getString(KEY_DEVICE_SECRET), item.getString(KEY_SERVER_NAME),
                    item.opt(KEY_DNS_NAME) as? String,
                )
            }
        } else {
            val legacy = Pairing(
                prefs.getString(KEY_URL, null) ?: return,
                prefs.getString(KEY_DEVICE_ID, null) ?: return,
                prefs.getString(KEY_DEVICE_SECRET, null) ?: return,
                prefs.getString(KEY_SERVER_NAME, null) ?: return,
            )
            listOf(legacy).also { check(prefs.edit().store(it).commit()) { "could not migrate pairing" } }
        }
        _connections.value = restored.associate { it.url to ConnectionStatus.Idle }
        _pairings.value = restored
    }

    private fun SharedPreferences.Editor.store(list: List<Pairing>): SharedPreferences.Editor {
        val records = JSONArray()
        for (pairing in list) {
            records.put(
                JSONObject().put(KEY_URL, pairing.url)
                    .put(KEY_DEVICE_ID, pairing.deviceId)
                    .put(KEY_DEVICE_SECRET, pairing.deviceSecret)
                    .put(KEY_SERVER_NAME, pairing.serverName)
                    .put(KEY_DNS_NAME, pairing.dnsName),
            )
        }
        return putString(KEY_PAIRINGS, records.toString())
            .remove(KEY_URL).remove(KEY_DEVICE_ID).remove(KEY_DEVICE_SECRET).remove(KEY_SERVER_NAME)
    }

    internal fun setConnection(pairing: Pairing, status: ConnectionStatus) {
        if (pairing in pairings.value) _connections.value += pairing.url to status
    }

    fun savePairing(pairing: Pairing) {
        val saved = pairings.value.associateBy { it.url } + (pairing.url to pairing)
        val next = saved.values.toList()
        if (next == pairings.value) return
        prefs.commitAsync { store(next) }
        _connections.value += pairing.url to ConnectionStatus.Idle
        _pairings.value = next
    }

    fun clearPairing(url: String) {
        val next = pairings.value.filterNot { it.url == url }
        if (next == pairings.value) return
        prefs.commitAsync { if (next.isEmpty()) clear() else store(next) }
        _pairings.value = next
        _connections.value -= url
        if (next.isNotEmpty()) return
        serviceWasOn.value = false
        pairingStatus.value = PairingStatus.Idle
        BlockedApps.revokeAll()
        clearActivity()
    }

    fun clearActivity() {
        storage.launch { activity.clear() }
    }

    fun markServiceOn() {
        if (serviceWasOn.value) return
        prefs.commitAsync { putBoolean(KEY_SERVICE_WAS_ON, true) }
        serviceWasOn.value = true
    }

    fun addAction(action: Action) {
        storage.launch { activity.add(action) }
    }
}
