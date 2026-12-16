package dev.fingertip.data

import android.content.Context
import dev.fingertip.mcp.TrustedComputers
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

// A later change must not reach disk before an earlier one. Writes outlive the screen and service.
private val storage = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

internal fun SharedPreferences.commitAsync(change: SharedPreferences.Editor.() -> Unit) = storage.launch {
    check(edit().apply(change).commit()) { "could not save preferences" }
}

object AgentState {
    private lateinit var ready: Deferred<Unit>
    lateinit var activity: ActivityRepository
        private set

    val serviceRunning = MutableStateFlow(false)

    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val control = PhoneControl(main)
    val paused = control.paused

    fun setPaused(paused: Boolean) = control.setPaused(paused)

    fun init(context: Context) {
        ready = storage.async {
            BlockedApps.init(context)
            TrustedComputers.init(context)
            activity = ActivityRepository(ActivityDatabase.open(context).actions())
        }
        storage.launch {
            awaitReady()
            activity.prune()
        }
    }

    suspend fun awaitReady() = ready.await()

    fun clearActivity() {
        storage.launch { activity.clear() }
    }


    fun addAction(action: Action) {
        storage.launch { activity.add(action) }
    }
}
