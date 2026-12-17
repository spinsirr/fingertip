package dev.fingertip.data

import android.app.Application
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.IOException
import java.net.InetAddress

class TailnetTest {
    @Test fun requiresOneMagicDnsSuffix() {
        assertEquals("test.ts.net", Tailnet.checkDomain("test.ts.net localdomain"))
        assertEquals("test.ts.net", Tailnet.checkDomain("TEST.ts.net."))
        for (wrong in listOf(null, "example.org", "a.ts.net b.ts.net", "bad.test.ts.net", "test.ts.net.example.org")) {
            assertThrows(IOException::class.java) { Tailnet.checkDomain(wrong) }
        }
    }

    @Test fun acceptsOnlyCanonicalAddressesInTheTailnetRange() {
        for (host in listOf("100.64.0.8", "100.127.255.254")) assertTrue(Tailnet.isTailAddress(host))
        for (host in listOf("localhost", "100.63.0.8", "100.128.0.8", "100.064.0.8", "100.64.0.8@127.0.0.1",
            "100.64.256.1", "0.0.0.0", "192.168.0.2", "127.0.0.1")) assertFalse(Tailnet.isTailAddress(host))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TailnetRecoveryTest {
    @Test fun waitsForTheSameAddressAndDomainAndReleasesTheCallback() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val connectivity = shadowOf(manager)
        val network = checkNotNull(manager.activeNetwork)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_VPN)
        connectivity.setNetworkCapabilities(network, capabilities)
        val previous = Tailnet.Listener(ShadowNetwork.newInstance(42), InetAddress.getByName("100.64.0.8"), "test.ts.net")
        val waiting = async { Tailnet.awaitListener(context, previous) }
        testScheduler.runCurrent()
        val callback = connectivity.networkCallbacks.single()
        // Android exposes LinkAddress to apps but hides its constructors from the SDK.
        val constructor = LinkAddress::class.java.getConstructor(InetAddress::class.java, Integer.TYPE)
        fun update(address: String, domain: String) {
            val link = LinkProperties().apply {
                setDnsServers(listOf(InetAddress.getByName("100.100.100.100")))
                setLinkAddresses(listOf(constructor.newInstance(InetAddress.getByName(address), 32)))
                domains = domain
            }
            connectivity.setLinkProperties(network, link)
            callback.onLinkPropertiesChanged(network, link)
            testScheduler.runCurrent()
        }
        update("100.64.0.8", "other.ts.net")
        assertFalse(waiting.isCompleted)
        update("100.64.0.9", "test.ts.net")
        assertFalse(waiting.isCompleted)
        update("100.64.0.8", "TEST.ts.net.")
        assertEquals(previous.copy(network = network), waiting.await())
        assertTrue(connectivity.networkCallbacks.isEmpty())

        assertEquals(waiting.await(), Tailnet.awaitListener(context, previous))
        assertTrue(connectivity.networkCallbacks.isEmpty())
        val cancelled = async { Tailnet.awaitListener(context, previous.copy(domain = "other.ts.net")) }
        testScheduler.runCurrent()
        assertEquals(1, connectivity.networkCallbacks.size)
        cancelled.cancelAndJoin()
        assertTrue(connectivity.networkCallbacks.isEmpty())
    }
}
