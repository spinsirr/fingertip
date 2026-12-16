package dev.fingertip.ui

import dev.fingertip.data.ConnectionStatus
import dev.fingertip.data.Pairing
import dev.fingertip.data.PairingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComputersTest {
    @Test
    fun homeShowsTheControllerAndStaysAvailableWhenAnotherMacFails() {
        val first = Pairing("ws://100.64.0.1:8765/ws", "one", "secret1", "Mac")
        val second = Pairing("ws://100.64.0.2:8765/ws", "two", "secret2", "Mac")
        val state = MainUiState(
            version = "1", sideloaded = true, device = DeviceChecks(true, Tailscale.On),
            pairings = listOf(first, second), pairingStatus = PairingStatus.Idle,
            connections = mapOf(first.url to ConnectionStatus.Ready, second.url to ConnectionStatus.Ready),
            serviceRunning = true, serviceWasOn = true, paused = false,
            controller = "Agent", controllerUrl = second.url, activity = ActivityUiState.Empty,
        )
        assertEquals(second, state.computer)
        assertNotEquals(state.label(first), state.label(second))
        assertNull(state.copy(controller = null, controllerUrl = null).computer)
        val failed = state.copy(connections = state.connections + (first.url to ConnectionStatus.Rejected))
        assertEquals(Screen.Connected, failed.screen)
        assertEquals(second, failed.computer)
        assertEquals(Screen.Paused, failed.copy(paused = true).screen)
        assertEquals(Screen.Waiting, failed.copy(connections = failed.connections - second.url).screen)
    }
}
