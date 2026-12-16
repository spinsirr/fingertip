package dev.fingertip.data

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Runs the one-time pairing exchange from the screen, so the user can pair
 * before the accessibility service is on. [AgentService] opens the lasting link.
 */
class PairingClient(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun pair(payload: QrPayload) {
        // The token is single use: a second attempt is refused, and its refusal can land first and drop the real pairing.
        check(AgentState.pairingStatus.value !is PairingStatus.InProgress) { "a pairing attempt is already running" }
        val listener = Listener(payload)
        AgentState.pairingStatus.value = listener.attempt
        try {
            Tailnet.connect(context, client, payload.url, payload.dnsName, listener)
        } catch (e: IOException) {
            listener.fail(PairingFailure.Tailnet, e.message.orEmpty())
        }
    }

    private fun deviceName(): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL

    private inner class Listener(private val payload: QrPayload) : WebSocketListener() {
        val attempt = PairingStatus.InProgress(payload.serverName)
        private var sent = false

        private fun finish(status: PairingStatus, pairing: Pairing? = null) = main.post {
            if (AgentState.pairingStatus.value !== attempt) return@post
            if (pairing != null) AgentState.savePairing(pairing)
            AgentState.pairingStatus.value = status
        }

        fun fail(reason: PairingFailure, detail: String) {
            Log.w(TAG, "pairing failed: $detail")
            finish(PairingStatus.Failed(reason))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            try {
                val json = JSONObject(text)
                when (val type = json.optString("type")) {
                    "challenge" -> {
                        if (sent || json.opt("dnsName") != payload.dnsName || AgentState.pairingStatus.value !== attempt) {
                            fail(PairingFailure.Tailnet, "unexpected pairing challenge")
                            webSocket.cancel()
                            return
                        }
                        val message = Protocol.pairMessage(payload.token, deviceName(), Build.MODEL, Build.VERSION.SDK_INT)
                        sent = webSocket.send(message.toString())
                    }
                    "paired" -> {
                        if (!sent) throw ProtocolException("No pairing request")
                        val pairing = Protocol.parsePaired(json, payload.url).copy(dnsName = payload.dnsName)
                        finish(PairingStatus.Idle, pairing)
                        webSocket.close(1000, "paired")
                    }
                    "error" -> {
                        val code = json.optString("code")
                        fail(if (code == "bad_token") PairingFailure.BadToken else PairingFailure.Other, "Mac refused pairing: $code")
                        webSocket.close(1000, null)
                    }
                    else -> Log.w(TAG, "ignoring message type \"$type\" during pairing")
                }
            } catch (e: JSONException) {
                fail(PairingFailure.Other, "bad message from Mac: ${e.message}")
                webSocket.cancel()
            } catch (e: ProtocolException) {
                fail(PairingFailure.Other, "bad paired message from Mac: ${e.message}")
                webSocket.cancel()
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            val failure = if (code == Protocol.CLOSE_TAILNET) PairingFailure.Tailnet else PairingFailure.Other
            fail(failure, "Mac closed the link before pairing (code $code $reason)")
            webSocket.close(1000, null)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val failure = if (response?.code == 403 || response?.code == 503) PairingFailure.Tailnet else PairingFailure.Unreachable
            fail(failure, "could not reach ${payload.url}: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "PairingClient"
    }
}
