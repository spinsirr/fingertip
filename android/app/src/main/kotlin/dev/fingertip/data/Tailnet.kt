package dev.fingertip.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.net.InetAddress

internal object Tailnet {
    data class Listener(val network: Network, val address: InetAddress, val domain: String)

    private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

    private fun deny(): Nothing = throw IOException("Cannot verify the same Tailscale network")

    internal fun isTailAddress(address: String): Boolean {
        val parts = address.split('.')
        return parts.size == 4 && parts[0] == "100" && parts[1].toIntOrNull() in 64..127 &&
            parts.all { it.toUByteOrNull()?.toString() == it }
    }

    internal fun checkDomain(domains: String?): String {
        val suffix = domains.orEmpty().split(' ', ',').map { it.trimEnd('.').lowercase() }
            .singleOrNull { it.endsWith(".ts.net") } ?: deny()
        if (!label.matches(suffix.removeSuffix(".ts.net"))) deny()
        return suffix
    }

    /** Never fall back to a wildcard, Wi-Fi or mobile data. */
    fun listenerNetwork(context: Context): Listener {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val vpn = manager.activeNetwork ?: deny()
        if (manager.getNetworkCapabilities(vpn)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) deny()
        val link = manager.getLinkProperties(vpn) ?: deny()
        if (link.dnsServers.none { it.hostAddress == "100.100.100.100" }) deny()
        val domain = checkDomain(link.domains)
        val address = link.linkAddresses.map { it.address }.singleOrNull { isTailAddress(it.hostAddress.orEmpty()) } ?: deny()
        return Listener(vpn, address, domain)
    }

    suspend fun awaitListener(context: Context, previous: Listener): Listener {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val changes = Channel<Unit>(Channel.CONFLATED)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { changes.trySend(Unit) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { changes.trySend(Unit) }
            override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) { changes.trySend(Unit) }
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) { if (!blocked) changes.trySend(Unit) }
        }
        manager.registerDefaultNetworkCallback(callback)
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val current = try {
                    listenerNetwork(context)
                } catch (_: IOException) {
                    // Android can report the VPN before it has the address and DNS settings.
                    null
                }
                if (current != null && current.address == previous.address && current.domain == previous.domain) return current
                changes.receive()
            }
        } finally {
            manager.unregisterNetworkCallback(callback)
        }
    }
}
