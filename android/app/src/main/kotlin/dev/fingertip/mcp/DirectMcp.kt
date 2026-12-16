package dev.fingertip.mcp

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import dev.fingertip.data.AgentState
import dev.fingertip.data.Tailnet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket

/** The owner explicitly starts either a one-hour manual grant or a paired listener. */
internal object DirectMcp {
    private class Grant(val peer: String?, val pair: Boolean) {
        val expires = if (peer == null) Long.MAX_VALUE else SystemClock.elapsedRealtime() + 3_600_000
    }
    class Active(val peer: String, val url: String, val token: String?, val auth: PairAuth?)
    private val requested = MutableStateFlow<Grant?>(null)
    private val current = MutableStateFlow<Active?>(null)
    val active = current.asStateFlow()
    val failed = MutableStateFlow(false)

    fun start(peer: String? = null, pair: Boolean = false) {
        require(peer == null || Tailnet.isTailAddress(peer))
        if (!AgentState.serviceRunning.value || requested.value != null) return
        failed.value = false
        requested.value = Grant(peer, pair)
    }

    fun stop() {
        requested.value = null
        current.value = null
        AgentState.control.disconnected()
    }

    suspend fun watch(context: Context, command: Command) {
        requested.collectLatest { grant ->
            if (grant == null) return@collectLatest
            fun authorized() = requested.value === grant && SystemClock.elapsedRealtime() < grant.expires
            try {
                withContext(Dispatchers.IO) {
                    val network = Tailnet.listenerNetwork(context)
                    val ip = network.second.hostAddress ?: throw IOException()
                    if (ip == grant.peer) throw IOException()
                    val token = grant.peer?.let { nonce() }
                    val keyguard = context.getSystemService(KeyguardManager::class.java)
                    val auth = if (grant.peer != null) null else PairAuth(
                        TrustedComputers.phoneKey(), ip, SystemClock::elapsedRealtime, { TrustedComputers.devices.value },
                        { device ->
                            if (!authorized() || keyguard.isKeyguardLocked) throw IOException()
                            TrustedComputers.save(device)
                        },
                        { authorized() && !keyguard.isKeyguardLocked },
                    )
                    ServerSocket().use { listener ->
                        listener.bind(InetSocketAddress(network.second, 8766), 4)
                        if (grant.pair) auth?.open()
                        withContext(Dispatchers.Main.immediate) {
                            if (authorized()) current.value = Active(grant.peer ?: "Paired computers", "http://$ip:8766/mcp", token, auth)
                        }
                        val listenerJob = if (auth == null) null else launch(Dispatchers.Main.immediate) {
                            val trusted = TrustedComputers.devices
                            combine(trusted, auth.window) { devices, _ -> devices }.collect { devices ->
                                if (requested.value !== grant) return@collect
                                if (trusted.value.isEmpty() && auth.window.value == null) {
                                    stop()
                                    return@collect
                                }
                                val owner = AgentState.control.working.value?.controller ?: return@collect
                                if (devices.none { owner.startsWith(it.key + ":") }) AgentState.control.disconnected()
                            }
                        }
                        try {
                            McpHttp(listener, grant.peer, token, {
                                authorized() && Tailnet.listenerNetwork(context) == network
                            }, auth, onEnd = { session ->
                                withContext(Dispatchers.Main.immediate) { AgentState.control.endSession(session) }
                            }) { session, name, args ->
                                withContext(Dispatchers.Main.immediate) {
                                    if (!authorized()) throw IOException()
                                    if (auth != null) {
                                        if (TrustedComputers.devices.value.none { session.startsWith(it.key + ":") }) throw IOException()
                                        command(session, name, args)
                                    } else {
                                        withTimeoutOrNull(grant.expires - SystemClock.elapsedRealtime()) {
                                            command(session, name, args)
                                        } ?: throw IOException()
                                    }
                                }
                            }.serve()
                        } finally {
                            listenerJob?.cancel()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (authorized()) failed.value = true
            } finally {
                if (requested.value === grant) stop()
            }
        }
    }
}
