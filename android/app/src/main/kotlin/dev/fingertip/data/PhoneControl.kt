package dev.fingertip.data

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Commands and changes to control run on the main thread. */
internal class PhoneControl(private val scope: CoroutineScope, private val clock: () -> Long = SystemClock::elapsedRealtime) {
    sealed interface Access {
        data class Granted(val action: Action) : Access
        data object Busy : Access
        data object Paused : Access
        data object Invalid : Access
    }
    data class Working(val url: String, val controller: String, val action: Action, val expiresAt: Long? = null)

    private val _paused = MutableStateFlow(false)
    val paused = _paused.asStateFlow()
    private val _working = MutableStateFlow<Working?>(null)
    val working = _working.asStateFlow()
    private var running = 0
    private var expiry: Job? = null

    fun setPaused(paused: Boolean) {
        if (paused) release()
        _paused.value = paused
    }

    fun begin(url: String, controller: String?, describe: (newController: Boolean) -> Action): Access {
        if (controller.isNullOrBlank()) return Access.Invalid
        if (paused.value) return Access.Paused
        // Android can defer the timer while the phone sleeps.
        val deadline = working.value?.expiresAt
        if (deadline != null && clock() >= deadline) release()
        val owner = working.value
        if (owner == null && running > 0) return Access.Busy
        if (owner != null && (owner.url != url || owner.controller != controller)) return Access.Busy
        val action = describe(owner == null)
        expiry?.cancel()
        running++
        _working.value = Working(url, controller, action)
        return Access.Granted(action)
    }

    fun finish() {
        running--
        if (running > 0) return
        val owner = working.value ?: return
        _working.value = owner.copy(expiresAt = clock() + ActivityRepository.WORKING_MS)
        expiry = scope.launch {
            delay(ActivityRepository.WORKING_MS)
            release()
        }
    }

    fun disconnected(url: String) {
        if (working.value?.url == url) release()
    }

    private fun release() {
        expiry?.cancel()
        // Keep the running count until all commands from the old session finish.
        _working.value = null
    }
}
