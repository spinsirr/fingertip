package dev.fingertip.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class TailnetTest {
    private val url = "ws://100.64.0.8:8765/ws"
    private val name = "mac.test.ts.net"
    private val domains = "test.ts.net localdomain"

    @Test
    fun checksTheNetworkAndAddressBeforePairingOrReconnecting() {
        Tailnet.checkPeer(url, name, domains, listOf("other.test.ts.net")) {
            assertEquals(name, it)
            listOf("100.64.0.8")
        }
        assertThrows(IOException::class.java) {
            Tailnet.checkPeer(url, name, domains, emptyList()) { listOf("100.64.0.9") }
        }
        for (foreign in listOf("mac.foreign.ts.net", "mac.test.ts.net.evil", "mac.sub.test.ts.net", "")) {
            assertThrows(IOException::class.java) {
                Tailnet.checkPeer(url, foreign, domains, emptyList()) { error("foreign name reached DNS") }
            }
        }
        for (wrong in listOf(null, "foreign.ts.net", "test.ts.net other.ts.net")) {
            assertThrows(IOException::class.java) {
                Tailnet.checkPeer(url, name, wrong, emptyList()) { error("wrong network reached DNS") }
            }
        }
        assertThrows(IOException::class.java) {
            Tailnet.checkPeer(url, name, domains, listOf("old.foreign.ts.net")) { error("mixed tailnets") }
        }
    }

    @Test
    fun legacySocketsStillRequireAnExactTailnetEndpoint() {
        Tailnet.checkPeer(url, null, domains, listOf(null)) { error("legacy name is not available yet") }
        for (host in listOf("localhost", "100.63.0.8", "100.128.0.8", "100.064.0.8", "100.64.0.8@127.0.0.1")) {
            assertThrows(IOException::class.java) {
                Tailnet.checkPeer("ws://$host:8765/ws", null, domains, listOf(null)) { emptyList() }
            }
        }
    }
}
