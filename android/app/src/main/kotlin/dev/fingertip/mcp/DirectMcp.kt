package dev.fingertip.mcp

import android.content.Context
import android.os.SystemClock
import dev.fingertip.data.AgentState
import dev.fingertip.data.Tailnet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.Base64

/** One user-authorized peer for one hour. No credentials in preferences, URLs or logs. */
internal object DirectMcp {
    private class Grant(val peer: String) {
        val expires = SystemClock.elapsedRealtime() + 3_600_000
    }
    class Active(val peer: String, val url: String, val token: String)
    private val requested = MutableStateFlow<Grant?>(null)
    private val current = MutableStateFlow<Active?>(null)
    val active = current.asStateFlow()
    val failed = MutableStateFlow(false)

    fun start(peer: String) {
        require(Tailnet.isTailAddress(peer))
        if (!AgentState.serviceRunning.value || requested.value != null) return
        failed.value = false
        requested.value = Grant(peer)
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
                    val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24).also(SecureRandom()::nextBytes))
                    ServerSocket().use { listener ->
                        listener.bind(InetSocketAddress(network.second, 8766), 4)
                        withContext(Dispatchers.Main.immediate) {
                            if (authorized()) current.value = Active(grant.peer, "http://$ip:8766/mcp", token)
                        }
                        McpHttp(listener, grant.peer, token, {
                            authorized() && Tailnet.listenerNetwork(context) == network
                        }) { session, name, args ->
                            withContext(Dispatchers.Main.immediate) {
                                if (!authorized()) throw IOException()
                                withTimeoutOrNull(grant.expires - SystemClock.elapsedRealtime()) {
                                    command(session, name, args)
                                } ?: throw IOException()
                            }
                        }.serve()
                    }
                }
            } catch (_: IOException) {
                if (authorized()) failed.value = true
            } catch (_: SecurityException) {
                if (authorized()) failed.value = true
            } finally {
                if (requested.value === grant) stop()
            }
        }
    }
}
