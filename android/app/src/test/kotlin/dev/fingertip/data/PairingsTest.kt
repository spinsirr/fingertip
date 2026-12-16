package dev.fingertip.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PairingsTest {
    @Test
    fun addingReplacingAndRemovingOneMacPreservesTheOtherMacAndActivity() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)
        val old = Pairing("ws://100.64.0.1:9000/ws", "one", "secret1", "Mac")
        val other = Pairing("ws://100.64.0.2:9000/ws", "two", "secret2", "Mac", "two.example.ts.net")
        check(
            prefs.edit().putString("url", old.url).putString("deviceId", old.deviceId)
                .putString("deviceSecret", old.deviceSecret).putString("serverName", old.serverName)
                .putBoolean("serviceWasOn", true).commit(),
        )
        AgentState.init(context)
        AgentState.awaitReady()
        assertEquals(listOf(old), AgentState.pairings.value)
        assertFalse(prefs.contains("deviceSecret"))
        AgentState.savePairing(other)
        AgentState.setConnection(other, ConnectionStatus.Ready)
        val renewed = old.copy(deviceSecret = "secret3", dnsName = "one.example.ts.net")
        AgentState.savePairing(renewed)
        AgentState.setConnection(old, ConnectionStatus.Rejected)
        assertEquals(ConnectionStatus.Idle, AgentState.connections.value[old.url])
        assertEquals(ConnectionStatus.Ready, AgentState.connections.value[other.url])
        prefs.commitAsync {}.join()
        AgentState.init(context)
        AgentState.awaitReady()
        assertEquals(listOf(renewed, other), AgentState.pairings.value)

        AgentState.activity.add(Action(atMillis = System.currentTimeMillis(), kind = ActionKind.ReadScreen, description = "Read"))
        AgentState.setConnection(other, ConnectionStatus.Ready)
        AgentState.clearPairing(renewed.url)
        prefs.commitAsync {}.join()
        assertEquals(listOf(other), AgentState.pairings.value)
        assertEquals(mapOf(other.url to ConnectionStatus.Ready), AgentState.connections.value)
        assertTrue(AgentState.serviceWasOn.value)
        assertEquals(1, AgentState.activity.actions.first().size)
        AgentState.clearPairing(other.url)
        prefs.commitAsync {}.join()
        assertTrue(AgentState.pairings.value.isEmpty())
        assertTrue(AgentState.connections.value.isEmpty())
        assertFalse(AgentState.serviceWasOn.value)
        assertTrue(prefs.all.isEmpty())
        withTimeout(5_000) { AgentState.activity.actions.first { it.isEmpty() } }
        Unit
    }
}
