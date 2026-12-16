package dev.fingertip.mcp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPair
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec

internal class Computer(val ip: String, val name: String, val key: String) {
    val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(key.decode64())) as ECPublicKey
    init {
        require(publicKey.params.order == org.bouncycastle.crypto.ec.CustomNamedCurves.getByName("secp256r1").n)
        require(publicKey.encoded.b64() == key && NAME.matches(name))
    }
    companion object { val NAME = Regex("[A-Za-z0-9_.-]{1,64}") }
}

internal class PairWindow(val code: String, val expires: Long) {
    private val left = MutableStateFlow(3)
    val remaining = left.asStateFlow()

    fun useAttempt() {
        require(left.value > 0)
        left.value--
    }
}

/** Trust records outlive the listener. Codes, pending proofs and tokens never do. */
internal class PairAuth(
    private val phone: KeyPair,
    private val address: String,
    private val clock: () -> Long,
    private val trusted: () -> List<Computer>,
    private val save: (Computer) -> Unit,
    private val pairingAllowed: () -> Boolean,
) {
    private val phoneKey = phone.public.encoded.b64()
    private val pairing = MutableStateFlow<PairWindow?>(null)
    val window = pairing.asStateFlow()
    private class Pending(val ip: String, val computer: Computer, val proof: Spake.Proof)
    private val proofs = mutableMapOf<String, Pending>()
    private class Challenge(val device: Computer, val text: String, val expires: Long)
    private val challenges = linkedMapOf<String, Challenge>()
    private class Ticket(val device: Computer, val value: ByteArray, val expires: Long)
    private val tickets = mutableListOf<Ticket>()

    @Synchronized fun open(): PairWindow {
        close()
        val code = random.nextInt(1_000_000).toString().padStart(6, '0')
        return PairWindow(code, clock() + 120_000).also { pairing.value = it }
    }

    @Synchronized fun close() {
        pairing.value = null
        proofs.clear()
    }

    private fun current(): PairWindow? = pairing.value?.takeIf { clock() < it.expires && pairingAllowed() }

    fun trusts(device: Computer) = device in trusted()

    fun accepts(ip: String) = current() != null || trusted().any { it.ip == ip }

    @Synchronized fun authorize(ip: String, header: String?): Computer? {
        if (header == null) return null
        val bytes = header.toByteArray()
        tickets.removeAll { it.expires <= clock() || it.device !in trusted() }
        return tickets.find { it.device.ip == ip && MessageDigest.isEqual(bytes, it.value) }?.device
    }

    /** A one-shot CLI must not crowd long-running adapters out of the ticket limit. */
    @Synchronized fun retire(device: Computer, header: String) {
        val bytes = header.toByteArray()
        tickets.removeAll { it.device === device && MessageDigest.isEqual(bytes, it.value) }
    }

    /** Never echo invalid input, credentials or provider exceptions. */
    @Synchronized fun exchange(ip: String, path: String, text: String): Reply {
        if (text.length > 2048) return Reply(413)
        return try {
            // All authentication fields are flat strings. Reject nesting before parsing.
            require(text.count { it == '{' } == 1 && '[' !in text)
            val json = JSONObject(text)
            val output = when (path) {
                "/pair/start" -> start(ip, json)
                "/pair/finish" -> finish(ip, json)
                "/auth/challenge" -> challenge(ip, json)
                "/auth/token" -> token(ip, json)
                else -> return Reply(404)
            }
            Reply(200, output.toString())
        } catch (_: Exception) {
            Reply(403)
        }
    }

    private fun start(ip: String, json: JSONObject): JSONObject {
        val window = requireNotNull(current())
        window.useAttempt()
        try {
            val computer = Computer(ip, json.getString("name"), json.getString("key"))
            val proof = Spake.respond(window.code, "ft1:desktop:${computer.name}:${computer.key}",
                "ft1:phone:$address:$phoneKey", json.getString("point").decode64())
            require(current() === window)
            val id = nonce()
            proofs[id] = Pending(ip, computer, proof)
            return JSONObject().put("id", id).put("key", phoneKey).put("point", proof.point.b64())
        } finally {
            if (window.remaining.value == 0 && proofs.isEmpty()) close()
        }
    }

    private fun finish(ip: String, json: JSONObject): JSONObject {
        val window = requireNotNull(current())
        val pending = requireNotNull(proofs.remove(json.getString("id")))
        try {
            require(ip == pending.ip && MessageDigest.isEqual(pending.proof.client, json.getString("proof").decode64()))
            require(current() === window)
            save(pending.computer)
            close()
            return JSONObject().put("proof", pending.proof.phone.b64())
        } finally {
            if (window.remaining.value == 0 && proofs.isEmpty()) close()
        }
    }

    private fun challenge(ip: String, json: JSONObject): JSONObject {
        val device = trusted().single { it.ip == ip && it.key == json.getString("key") }
        val client = json.getString("nonce")
        require(client.decode64().size == 24)
        val server = nonce()
        val text = "ft1:$address:$phoneKey:${device.key}:$client:$server"
        challenges.entries.removeAll { it.value.expires <= clock() }
        if (challenges.size >= 32) challenges.remove(challenges.keys.first())
        challenges[server] = Challenge(device, text, clock() + 30_000)
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(phone.private)
            update("phone:$text".toByteArray())
            sign()
        }
        return JSONObject().put("nonce", server).put("signature", signature.b64())
    }

    private fun token(ip: String, json: JSONObject): JSONObject {
        val c = requireNotNull(challenges.remove(json.getString("nonce")))
        require(c.device.ip == ip && c.device in trusted() && c.expires > clock())
        val valid = Signature.getInstance("SHA256withECDSA").run {
            initVerify(c.device.publicKey)
            update("desktop:${c.text}".toByteArray())
            verify(json.getString("signature").decode64())
        }
        require(valid)
        val token = nonce()
        tickets.removeAll { it.expires <= clock() || it.device !in trusted() }
        if (tickets.count { it.device === c.device } >= 16) tickets.remove(tickets.first { it.device === c.device })
        tickets.add(Ticket(c.device, "Bearer $token".toByteArray(), clock() + 3_600_000))
        return JSONObject().put("token", token).put("expiresIn", 3600)
    }
}
