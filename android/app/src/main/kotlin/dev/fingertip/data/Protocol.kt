package dev.fingertip.data

import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class QrPayload(val url: String, val token: String, val serverName: String, val dnsName: String)

data class Pairing(
    val url: String,
    val deviceId: String,
    val deviceSecret: String,
    val serverName: String,
    val dnsName: String? = null,
)

class ProtocolException(message: String) : Exception(message)

/** Stable failure codes in command results. The Mac adds the next step for the agent. */
enum class ErrorCode {
    LOCKED,
    SENSITIVE,
    DECLINED,
    PAUSED,
    BUSY,
    BLOCKED_APP,
    STALE_NODE,
    NO_MATCH,
    AMBIGUOUS,
    NO_WINDOW,
    NOT_INSTALLED,
    LAUNCH_BLOCKED,
    NOT_SCROLLABLE,
    NOT_EDITABLE,
    SECURE_WINDOW,
    ACTION_FAILED,
    BAD_ARGS,
    UNSUPPORTED,
    INTERNAL,
    ;

    val wire: String get() = name.lowercase()
}

object Protocol {
    const val VERSION = 2
    const val CLOSE_UNAUTHORIZED = 4401
    const val CLOSE_TAILNET = 4403

    fun parseQr(text: String): QrPayload {
        val json = try {
            JSONObject(text)
        } catch (e: JSONException) {
            throw ProtocolException("QR code is not Fingertip JSON: ${e.message}")
        }
        val version = json.optInt("v", -1)
        if (version != VERSION) throw ProtocolException("QR code has protocol version $version, app supports $VERSION")
        val url = requireString(json, "url")
        if (!url.startsWith("ws://") && !url.startsWith("wss://")) {
            throw ProtocolException("QR url must start with ws:// or wss://: $url")
        }
        return QrPayload(url, requireString(json, "token"), requireString(json, "name"), requireString(json, "dnsName"))
    }

    fun pairMessage(token: String, deviceName: String, model: String, androidSdk: Int): JSONObject =
        JSONObject()
            .put("type", "pair")
            .put("token", token)
            .put("deviceName", deviceName)
            .put("model", model)
            .put("androidSdk", androidSdk)

    fun parsePaired(json: JSONObject, url: String): Pairing = Pairing(
        url = url,
        deviceId = requireString(json, "deviceId"),
        deviceSecret = requireString(json, "deviceSecret"),
        serverName = requireString(json, "serverName"),
    )

    class Authentication(val message: JSONObject, private val proof: String) {
        fun accepts(ready: JSONObject): Boolean =
            MessageDigest.isEqual(proof.toByteArray(), ready.optString("proof").toByteArray())
    }

    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val random by lazy { SecureRandom() }

    fun authenticate(pairing: Pairing, nonce: String, dnsName: String): Authentication {
        // The Mac must never ask the phone to sign a ready proof as a challenge.
        val decoded = try {
            Base64.getUrlDecoder().decode(nonce)
        } catch (_: IllegalArgumentException) {
            throw ProtocolException("Invalid challenge nonce")
        }
        if (decoded.size != 32 || encoder.encodeToString(decoded) != nonce) {
            throw ProtocolException("Invalid challenge nonce")
        }
        val phoneNonce = encoder.encodeToString(ByteArray(32).also(random::nextBytes))
        val message = JSONObject()
            .put("type", "auth")
            .put("deviceId", pairing.deviceId)
            .put("mac", hmacHex(pairing.deviceSecret, nonce))
            .put("phoneNonce", phoneNonce)
        val proof = hmacHex(pairing.deviceSecret, "ready:$phoneNonce:$nonce:$dnsName")
        return Authentication(message, proof)
    }

    fun hmacHex(deviceSecret: String, nonce: String): String {
        val key = try {
            Base64.getUrlDecoder().decode(deviceSecret)
        } catch (e: IllegalArgumentException) {
            throw ProtocolException("deviceSecret is not base64url: ${e.message}")
        }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(nonce.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun okResult(id: String, data: JSONObject): JSONObject =
        JSONObject().put("type", "result").put("id", id).put("ok", true).put("data", data)

    fun errorResult(id: String, code: ErrorCode, error: String): JSONObject =
        JSONObject().put("type", "result").put("id", id).put("ok", false).put("code", code.wire).put("error", error)

    fun requireString(json: JSONObject, key: String): String {
        val value = json.opt(key)
        if (value !is String || value.isEmpty()) throw ProtocolException("missing string field \"$key\"")
        return value
    }
}
