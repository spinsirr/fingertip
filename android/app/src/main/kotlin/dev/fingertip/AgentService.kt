package dev.fingertip

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import dev.fingertip.data.Action
import dev.fingertip.data.ActionKind
import dev.fingertip.data.AgentState
import dev.fingertip.data.BlockedApps
import dev.fingertip.data.ConnectionStatus
import dev.fingertip.data.ErrorCode
import dev.fingertip.data.Pairing
import dev.fingertip.data.PhoneControl.Access
import dev.fingertip.data.Problem
import dev.fingertip.data.Protocol
import dev.fingertip.data.ProtocolException
import dev.fingertip.data.Tailnet
import dev.fingertip.service.BlockedAppException
import dev.fingertip.service.CommandException
import dev.fingertip.service.CommandRunner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Each paired Mac has a separate connection. All changes to phone control run on the main thread. */
class AgentService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var client: OkHttpClient
    private lateinit var runner: CommandRunner
    private val links = mutableMapOf<String, Link>()

    private inner class Link(var target: Pairing) {
        val job = scope.launch { maintain(this@Link) }
    }

    override fun onServiceConnected() {
        runner = CommandRunner(this)
        AgentState.serviceRunning.value = true
        scope.launch {
            client = withContext(Dispatchers.IO) {
                // The Mac pings every 20 seconds.
                OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
            }
            AgentState.awaitReady()
            AgentState.pairings.collect { use(it) }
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
        use(emptyList())
        scope.cancel()
        AgentState.serviceRunning.value = false
    }

    private fun use(pairings: List<Pairing>) {
        for (removed in links.values.filter { it.target !in pairings }) {
            links.remove(removed.target.url)
            removed.job.cancel()
            AgentState.control.disconnected(removed.target.url)
            AgentState.setConnection(removed.target, ConnectionStatus.Idle)
        }
        if (pairings.isNotEmpty()) AgentState.markServiceOn()
        for (target in pairings) {
            links.getOrPut(target.url) { Link(target) }
        }
    }

    private suspend fun maintain(link: Link) {
        var attempt = 0
        AgentState.setConnection(link.target, ConnectionStatus.Connecting)
        while (true) {
            val code = try {
                coroutineScope {
                    val listener = Listener(link, this)
                    val socket = Tailnet.connect(this@AgentService, client, link.target.url, link.target.dnsName, listener)
                    try {
                        listener.closed.await()
                    } finally {
                        coroutineContext.cancelChildren()
                        socket.cancel()
                    }
                }
            } catch (e: IOException) {
                Log.w(TAG, "Tailnet check failed: ${e.message}")
                Protocol.CLOSE_TAILNET
            }
            currentCoroutineContext().ensureActive()
            val target = link.target
            AgentState.control.disconnected(target.url)
            if (code == Protocol.CLOSE_UNAUTHORIZED) {
                AgentState.setConnection(target, ConnectionStatus.Rejected)
                return
            }
            if (AgentState.connections.value[target.url] == ConnectionStatus.Ready) attempt = 0
            val status = if (code == Protocol.CLOSE_TAILNET) ConnectionStatus.Unverified else ConnectionStatus.Connecting
            AgentState.setConnection(target, status)
            val delaySeconds = minOf(30L, 1L shl minOf(attempt, 5))
            attempt++
            delay(delaySeconds * 1000)
        }
    }

    private suspend fun command(url: String, socket: WebSocket, json: JSONObject) {
        val id = json.opt("id")
        if (id !is String) {
            Log.e(TAG, "cmd without a string id, cannot reply")
            return
        }
        val name = json.optString("name")
        val args = json.optJSONObject("args") ?: JSONObject()
        val client = (json.opt("client") as? String)?.takeUnless { it.isBlank() }
        val receivedAt = System.currentTimeMillis()
        val kind = ActionKind.of(name)
        val access = AgentState.control.begin(url, json.opt("controller") as? String) { newController ->
            if (newController) runner.clearTree()
            // A launch belongs to the app it opens.
            val app = if (name == "launch") args.optString("package").ifEmpty { null } else rootInActiveWindow?.packageName?.toString()
            Action(atMillis = receivedAt, kind = kind, description = runner.describe(name, args), agent = client, app = app)
        }
        try {
            val reply = when (access) {
                Access.Invalid -> Protocol.errorResult(id, ErrorCode.BAD_ARGS, "The command needs a controller. Update Fingertip on the Mac.")
                Access.Busy -> Protocol.errorResult(id, ErrorCode.BUSY, "Another agent controls this phone.")
                Access.Paused -> {
                    AgentState.addAction(Action(atMillis = receivedAt, kind = kind, description = PAUSED_ERROR, problem = Problem.Blocked, agent = client))
                    Protocol.errorResult(id, ErrorCode.PAUSED, PAUSED_ERROR)
                }
                is Access.Granted -> execute(id, name, args, access.action)
            }
            withContext(Dispatchers.Default) {
                if (!socket.send(reply.toString())) Log.w(TAG, "link closed before the result of $name ($id) was sent")
            }
        } finally {
            if (access is Access.Granted) AgentState.control.finish()
        }
    }

    private suspend fun execute(id: String, name: String, args: JSONObject, action: Action): JSONObject = try {
        val result = Protocol.okResult(id, runner.run(name, args))
        AgentState.addAction(action)
        result
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: BlockedAppException) {
        AgentState.addAction(action.copy(problem = Problem.KeptOut, reason = BlockedApps.label(e.packageName), app = e.packageName))
        e.withheld?.let { Protocol.okResult(id, it) } ?: Protocol.errorResult(id, e.code, e.message!!)
    } catch (e: Exception) {
        val code = when (e) {
            is CommandException -> e.code
            is ProtocolException -> ErrorCode.BAD_ARGS
            else -> ErrorCode.INTERNAL
        }
        // A query, an input value or a candidate label may appear in an exception.
        Log.w(TAG, "Command failed: ${code.wire}")
        AgentState.addAction(action.copy(problem = Problem.Failed, reason = code.wire.replace('_', ' ')))
        Protocol.errorResult(id, code, if (e is CommandException) e.message!! else "The command failed.")
    }

    private enum class Phase { Challenge, Verifying, WaitingForReady, Ready }

    private inner class Listener(private val link: Link, private val session: CoroutineScope) : WebSocketListener() {
        private val target get() = link.target
        val closed = CompletableDeferred<Int?>()
        private var phase = Phase.Challenge
        private lateinit var verifiedName: String
        private lateinit var auth: Protocol.Authentication

        override fun onMessage(webSocket: WebSocket, text: String) {
            val json = try {
                JSONObject(text)
            } catch (e: JSONException) {
                Log.e(TAG, "Mac sent a frame that is not JSON")
                return
            }
            session.launch {
                if (closed.isCompleted || target !in AgentState.pairings.value) return@launch
                when (val type = json.optString("type")) {
                    "challenge" -> authenticate(webSocket, json)
                    "ready" -> {
                        if (phase != Phase.WaitingForReady) return@launch reject("unexpected ready")
                        if (!auth.accepts(json)) return@launch reject("invalid Mac proof")
                        phase = Phase.Ready
                        if (target.dnsName == null) {
                            link.target = target.copy(dnsName = verifiedName)
                            AgentState.savePairing(link.target)
                        }
                        AgentState.setConnection(target, ConnectionStatus.Ready)
                    }
                    "cmd" -> {
                        if (phase != Phase.Ready) return@launch reject("command before authentication")
                        command(target.url, webSocket, json)
                    }
                    "error" -> Log.w(TAG, "Mac error: ${json.optString("code")}")
                    else -> Log.w(TAG, "ignoring message type \"$type\"")
                }
            }
        }

        private suspend fun authenticate(socket: WebSocket, challenge: JSONObject) {
            if (phase != Phase.Challenge) return reject("unexpected challenge")
            phase = Phase.Verifying
            try {
                val nonce = Protocol.requireString(challenge, "nonce")
                Tailnet.verify(this@AgentService, target.url, target.dnsName, challenge)
                verifiedName = Protocol.requireString(challenge, "dnsName")
                auth = withContext(Dispatchers.Default) {
                    Protocol.authenticate(target, nonce, verifiedName)
                }
                if (closed.isCompleted || target !in AgentState.pairings.value) return
                if (!socket.send(auth.message.toString())) return reject("could not send authentication")
                phase = Phase.WaitingForReady
            } catch (e: IOException) {
                reject("Tailnet verification failed: ${e.message}", Protocol.CLOSE_TAILNET)
            } catch (e: ProtocolException) {
                reject("authentication failed: ${e.message}")
            }
        }

        private fun reject(reason: String, code: Int? = null) {
            Log.w(TAG, reason)
            closed.complete(code)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            Log.w(TAG, closeText(code, reason))
            closed.complete(code)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (session.isActive && !closed.isCompleted) {
                val code = if (response?.code == 403 || response?.code == 503) Protocol.CLOSE_TAILNET else null
                reject("Link failed: ${t.message ?: t.javaClass.simpleName}", code)
            }
        }
    }

    private fun closeText(code: Int, reason: String): String = when (code) {
        Protocol.CLOSE_UNAUTHORIZED -> "The Mac does not accept this pairing. Pair again."
        4000 -> "A newer link replaced this one"
        4408 -> "The Mac got no auth in time"
        else -> "The Mac closed the link (code $code${if (reason.isEmpty()) "" else ": $reason"})"
    }

    private companion object {
        const val TAG = "AgentService"
        const val PAUSED_ERROR = "The user paused control on the phone."
    }
}
