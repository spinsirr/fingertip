package dev.fingertip.service

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.fingertip.R
import dev.fingertip.mcp.DirectMcp
import dev.fingertip.data.AgentState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private enum class TileMode { Inactive, ServiceOff, On, Paused }

private fun tileMode(enabled: Boolean, serviceRunning: Boolean, paused: Boolean): TileMode = when {
    !enabled -> TileMode.Inactive
    !serviceRunning -> TileMode.ServiceOff
    paused -> TileMode.Paused
    else -> TileMode.On
}

private fun currentMode() =
    tileMode(DirectMcp.active.value != null, AgentState.serviceRunning.value, AgentState.paused.value)

/**
 * The Fingertip tile in Quick Settings. It pauses and resumes control with [AgentState.paused], the same
 * flag as the Pause button in the app. It is an active tile: [watch] asks the system for an update when
 * the state changes, so the system does not bind it each time the user opens Quick Settings.
 */
class ControlTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        show(currentMode())
    }

    override fun onClick() {
        super.onClick()
        when (currentMode()) {
            TileMode.On -> AgentState.setPaused(true)
            // Resuming gives an agent the phone again, so a locked phone asks for the unlock first.
            // [watch] updates the tile after the unlock.
            TileMode.Paused -> if (isLocked && isSecure) unlockAndRun { AgentState.setPaused(false) } else AgentState.setPaused(false)
            TileMode.Inactive, TileMode.ServiceOff -> return // The system sends no taps to an unavailable tile.
        }
        show(currentMode())
    }

    private fun show(mode: TileMode) {
        val tile = qsTile
        tile.state = when (mode) {
            TileMode.On -> Tile.STATE_ACTIVE
            TileMode.Paused -> Tile.STATE_INACTIVE
            TileMode.Inactive, TileMode.ServiceOff -> Tile.STATE_UNAVAILABLE
        }
        tile.subtitle = getString(
            when (mode) {
                TileMode.On -> R.string.tile_on
                TileMode.Paused -> R.string.tile_paused
                TileMode.Inactive -> R.string.tile_inactive
                TileMode.ServiceOff -> R.string.tile_service_off
            },
        )
        tile.updateTile()
    }

    companion object {
        fun watch(context: Context, scope: CoroutineScope) {
            val component = ComponentName(context, ControlTileService::class.java)
            scope.launch {
                combine(AgentState.serviceRunning, AgentState.paused, DirectMcp.active) { running, paused, direct ->
                    tileMode(direct != null, running, paused)
                }.distinctUntilChanged().collect {
                    requestListeningState(context, component)
                }
            }
        }
    }
}
