package dev.fingertip

import android.app.Application
import dev.fingertip.data.AgentState
import dev.fingertip.service.ControlTileService
import dev.fingertip.service.WorkingNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class FingertipApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        AgentState.init(this)
        scope.launch {
            AgentState.awaitReady()
            ControlTileService.watch(this@FingertipApp, scope)
            WorkingNotification(this@FingertipApp).start(scope)
        }
    }
}
