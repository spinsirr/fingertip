package dev.fingertip.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DirectStateTest {
    @Test fun onlyAnActiveGrantAndServiceEnableControl() {
        val state = MainUiState(
            version = "1", sideloaded = true, device = DeviceChecks(true, Tailscale.On),
            serviceRunning = true, paused = false, controller = null, activity = ActivityUiState.Empty,
        )
        assertEquals(Screen.Setup, state.screen)
        val enabled = state.copy(directPeer = "100.64.0.8")
        assertEquals(Screen.Connected, enabled.screen)
        assertEquals(Screen.Paused, enabled.copy(paused = true).screen)
        assertEquals(Screen.Setup, enabled.copy(serviceRunning = false).screen)
        assertEquals(Screen.Setup, enabled.copy(directPeer = null, paused = true).screen)
    }
}
