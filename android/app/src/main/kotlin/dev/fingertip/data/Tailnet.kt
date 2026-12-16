package dev.fingertip.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.net.Proxy

internal object Tailnet {
    private val endpoint = Regex("""wss?://([0-9.]+):([1-9][0-9]{0,4})/ws""")
    private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

    private fun deny(): Nothing = throw IOException("Cannot verify the same Tailscale network")

    private fun isTailAddress(address: String): Boolean {
        val parts = address.split('.')
        return parts.size == 4 && parts[0] == "100" && parts[1].toIntOrNull() in 64..127 &&
            parts.all { it.toUByteOrNull()?.toString() == it }
    }

    internal fun checkPeer(
        url: String,
        dnsName: String?,
        domains: String?,
        savedNames: List<String?>,
        resolve: (String) -> List<String?>,
    ) {
        val (_, address, port) = endpoint.matchEntire(url)?.groupValues ?: deny()
        if (!isTailAddress(address) || port.toInt() > 65535) deny()
        val suffix = domains.orEmpty().split(' ', ',').map { it.trimEnd('.').lowercase() }
            .singleOrNull { it.endsWith(".ts.net") } ?: deny()
        if (!label.matches(suffix.removeSuffix(".ts.net"))) deny()
        if (savedNames.any { it != null && it.substringAfter('.') != suffix }) deny()
        // A legacy record receives its first DNS name in the challenge, before authentication.
        if (dnsName == null) return
        if (!label.matches(dnsName.substringBefore('.')) || dnsName.substringAfter('.') != suffix) deny()
        if (address !in resolve(dnsName)) deny()
    }

    private suspend fun network(context: Context, url: String, dnsName: String?): Network = withContext(Dispatchers.IO) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val vpn = manager.activeNetwork ?: deny()
        if (manager.getNetworkCapabilities(vpn)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) deny()
        val link = manager.getLinkProperties(vpn) ?: deny()
        if (link.linkAddresses.none { isTailAddress(it.address.hostAddress.orEmpty()) }) deny()
        if (link.dnsServers.none { it.hostAddress == "100.100.100.100" }) deny()
        checkPeer(url, dnsName, link.domains, AgentState.pairings.value.map { it.dnsName }) { name ->
            vpn.getAllByName("$name.").map { it.hostAddress }
        }
        vpn
    }

    suspend fun connect(
        context: Context,
        client: OkHttpClient,
        url: String,
        dnsName: String?,
        listener: WebSocketListener,
    ): WebSocket {
        val vpn = network(context, url, dnsName)
        val bound = client.newBuilder().socketFactory(vpn.socketFactory).proxy(Proxy.NO_PROXY)
            .followRedirects(false).followSslRedirects(false).build()
        return bound.newWebSocket(Request.Builder().url(url).build(), listener)
    }

    suspend fun verify(context: Context, url: String, dnsName: String?, challenge: JSONObject) {
        val name = challenge.opt("dnsName") as? String ?: deny()
        if (dnsName != null && name != dnsName) deny()
        network(context, url, name)
    }
}
