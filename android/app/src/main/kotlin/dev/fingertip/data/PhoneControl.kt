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
    data class Working(val controller: String, val action: Action, val expiresAt: Long? = null)

    private val _paused = MutableStateFlow(false)
    val paused = _paused.asStateFlow()
    private val _working = MutableStateFlow<Working?>(null)
    val working = _working.asStateFlow()
    private var running = 0
    private var expiry: Job? = null
    private var screenshotController: String? = null

    // Idle control releases the screen, but the authenticated session can continue.
    val sessionController: String? get() = working.value?.controller ?: screenshotController

    fun setPaused(paused: Boolean) {
        if (paused) disconnected()
        _paused.value = paused
    }

    fun begin(controller: String?, describe: (newController: Boolean) -> Action): Access {
        if (controller.isNullOrBlank()) return Access.Invalid
        if (paused.value) return Access.Paused
        // Android can defer the timer while the phone sleeps.
        val deadline = working.value?.expiresAt
        if (deadline != null && clock() >= deadline) release()
        val owner = working.value
        if (owner == null && running > 0) return Access.Busy
        if (owner != null && owner.controller != controller) return Access.Busy
        val action = describe(owner == null)
        if (screenshotController != controller) screenshotController = null
        expiry?.cancel()
        running++
        _working.value = Working(controller, action)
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

    suspend fun authorizeScreenshots(ask: suspend () -> Unit) {
        val controller = checkNotNull(working.value).controller
        if (screenshotController == controller) return
        ask()
        if (working.value?.controller == controller) screenshotController = controller
    }

    fun endSession(controller: String) {
        if (sessionController == controller) disconnected()
    }

    fun disconnected() {
        screenshotController = null
        release()
    }

    private fun release() {
        expiry?.cancel()
        // Keep the running count until all commands from the old session finish.
        _working.value = null
    }
}
