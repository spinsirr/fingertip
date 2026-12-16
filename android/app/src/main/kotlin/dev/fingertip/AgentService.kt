package dev.fingertip

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import dev.fingertip.data.Action
import dev.fingertip.data.ActionKind
import dev.fingertip.data.AgentState
import dev.fingertip.data.BlockedApps
import dev.fingertip.data.ErrorCode
import dev.fingertip.data.PhoneControl.Access
import dev.fingertip.data.Problem
import dev.fingertip.data.Protocol
import dev.fingertip.data.ProtocolException
import dev.fingertip.mcp.DirectMcp
import dev.fingertip.mcp.PhoneRpc
import dev.fingertip.service.BlockedAppException
import dev.fingertip.service.CommandException
import dev.fingertip.service.CommandRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

class AgentService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var runner: CommandRunner

    override fun onServiceConnected() {
        runner = CommandRunner(this)
        scope.launch { runner.watchGlow() }
        AgentState.serviceRunning.value = true
        scope.launch {
            AgentState.awaitReady()
            DirectMcp.watch(this@AgentService, ::dispatch)
        }
    }

    // Events can come before onServiceConnected; no action waits on them then.
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (::runner.isInitialized) runner.onEvent(event)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent): Boolean {
        stop()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }

    private fun stop() {
        DirectMcp.stop()
        scope.cancel()
        AgentState.serviceRunning.value = false
    }

    private suspend fun dispatch(controller: String, name: String, args: JSONObject): JSONObject {
        val client = if (controller.substringAfterLast(':') == PhoneRpc.CONTROLLER) "Direct RPC" else "Direct MCP"
        val receivedAt = System.currentTimeMillis()
        val kind = ActionKind.of(name)
        val access = AgentState.control.begin(controller) { newController ->
            if (newController) runner.clearTree()
            // A launch belongs to the app it opens.
            val app = if (name == "launch") args.optString("package").ifEmpty { null } else rootInActiveWindow?.packageName?.toString()
            Action(atMillis = receivedAt, kind = kind, description = runner.describe(name, args), agent = client, app = app)
        }
        try {
            return when (access) {
                Access.Invalid -> Protocol.errorResult(ErrorCode.BAD_ARGS, "Missing controller.")
                Access.Busy -> Protocol.errorResult(ErrorCode.BUSY, "Another agent controls this phone.")
                Access.Paused -> {
                    AgentState.addAction(Action(atMillis = receivedAt, kind = kind, description = PAUSED_ERROR, problem = Problem.Blocked, agent = client))
                    Protocol.errorResult(ErrorCode.PAUSED, PAUSED_ERROR)
                }
                is Access.Granted -> execute(name, args, access.action)
            }
        } finally {
            if (access is Access.Granted) AgentState.control.finish()
        }
    }

    private suspend fun execute(name: String, args: JSONObject, action: Action): JSONObject = try {
        val result = Protocol.okResult(runner.run(name, args))
        AgentState.addAction(action)
        result
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: BlockedAppException) {
        AgentState.addAction(action.copy(problem = Problem.KeptOut, reason = BlockedApps.label(e.packageName), app = e.packageName))
        e.withheld?.let { Protocol.okResult(it) } ?: Protocol.errorResult(e.code, e.message!!)
    } catch (e: Exception) {
        val code = when (e) {
            is CommandException -> e.code
            is ProtocolException -> ErrorCode.BAD_ARGS
            else -> ErrorCode.INTERNAL
        }
        // A query, an input value or a candidate label may appear in an exception.
        Log.w(TAG, "Command failed: ${code.wire}")
        AgentState.addAction(action.copy(problem = Problem.Failed, reason = code.wire.replace('_', ' ')))
        Protocol.errorResult(code, if (e is CommandException) e.message!! else "The command failed.")
    }

    private companion object {
        const val TAG = "AgentService"
        const val PAUSED_ERROR = "The user paused control on the phone."
    }
}
