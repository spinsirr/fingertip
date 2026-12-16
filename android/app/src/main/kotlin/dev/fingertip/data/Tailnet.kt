package dev.fingertip.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.InetAddress

internal object Tailnet {
    private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

    private fun deny(): Nothing = throw IOException("Cannot verify the same Tailscale network")

    internal fun isTailAddress(address: String): Boolean {
        val parts = address.split('.')
        return parts.size == 4 && parts[0] == "100" && parts[1].toIntOrNull() in 64..127 &&
            parts.all { it.toUByteOrNull()?.toString() == it }
    }

    internal fun checkDomain(domains: String?) {
        val suffix = domains.orEmpty().split(' ', ',').map { it.trimEnd('.').lowercase() }
            .singleOrNull { it.endsWith(".ts.net") } ?: deny()
        if (!label.matches(suffix.removeSuffix(".ts.net"))) deny()
    }

    /** Never fall back to a wildcard, Wi-Fi or mobile data. */
    fun listenerNetwork(context: Context): Pair<Network, InetAddress> {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val vpn = manager.activeNetwork ?: deny()
        if (manager.getNetworkCapabilities(vpn)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) deny()
        val link = manager.getLinkProperties(vpn) ?: deny()
        if (link.dnsServers.none { it.hostAddress == "100.100.100.100" }) deny()
        checkDomain(link.domains)
        val address = link.linkAddresses.map { it.address }.singleOrNull { isTailAddress(it.hostAddress.orEmpty()) } ?: deny()
        return vpn to address
    }
}
