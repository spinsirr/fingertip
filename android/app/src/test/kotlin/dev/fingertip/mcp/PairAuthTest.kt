package dev.fingertip.mcp

import org.bouncycastle.util.encoders.Hex
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class PairAuthTest {
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
    private val phone = keys.generateKeyPair()
    private val desktop = keys.generateKeyPair()
    private val ip = "100.64.0.9"
    private var now = 0L
    private var unlocked = true
    private val trusted = mutableListOf<Computer>()
    private val auth = PairAuth(phone, "100.64.0.8", { now }, { trusted }, { trusted.add(it) }, { unlocked })
    private val pointA = "04a56fa807caaa53a4d28dbb9853b9815c61a411118a6fe516a8798434751470f9010153ac33d0d5f2047ffdb1a3e42c9b4e6be662766e1eeb4116988ede5f912c"
    private val pairing = JSONObject().put("point", Hex.decode(pointA).b64())
        .put("name", "desktop").put("key", desktop.public.encoded.b64()).toString()

    @Test fun rfc9382AppendixB() {
        val proof = Spake.calculate("server", "client", Hex.decode(pointA),
            BigInteger("2ee57912099d31560b3a44b1184b9b4866e904c49d12ac5042c97dca461b1a5f", 16),
            BigInteger("dcb60106f276b02606d8ef0a328c02e4b629f84f89786af5befb0bc75b6e66be", 16))
        assertEquals("58ad4aa88e0b60d5061eb6b5dd93e80d9c4f00d127c65b3b35b1b5281fee38f0", Hex.toHexString(proof.client))
        assertEquals("d3e2e547f1ae04f2dbdbf0fc4b79f8ecff2dff314b5d32fe9fcef2fb26dc459b", Hex.toHexString(proof.phone))
    }

    @Test fun noPairingWhileClosedLockedOrExpired() {
        assertEquals(403, auth.exchange(ip, "/pair/start", pairing).status)
        val window = auth.open()
        assertTrue(window.code.matches(Regex("[0-9]{6}")))
        unlocked = false
        assertEquals(403, auth.exchange(ip, "/pair/start", pairing).status)
        unlocked = true
        now = 120000
        assertEquals(403, auth.exchange(ip, "/pair/start", pairing).status)
        assertFalse(auth.accepts(ip))
    }

    @Test fun malformedOffersCannotLeaveExhaustedWindowOpen() {
        auth.open()
        repeat(3) { assertEquals(403, auth.exchange(ip, "/pair/start", "{}").status) }
        assertNull(auth.window.value)
        assertTrue(trusted.isEmpty())
    }

    @Test fun threeIncorrectProofsCloseTheWindow() {
        auth.open()
        repeat(3) {
            val offer = JSONObject(auth.exchange(ip, "/pair/start", pairing).body)
            val wrong = JSONObject().put("id", offer.getString("id")).put("proof", nonce()).toString()
            assertEquals(403, auth.exchange(ip, "/pair/finish", wrong).status)
            assertEquals(403, auth.exchange(ip, "/pair/finish", wrong).status)
        }
        assertNull(auth.window.value)
        assertEquals(403, auth.exchange(ip, "/pair/start", pairing).status)
        assertTrue(trusted.isEmpty())
    }

    private fun signChallenge(): String {
        val clientNonce = nonce()
        val key = desktop.public.encoded.b64()
        val request = JSONObject().put("nonce", clientNonce).put("key", key)
        val c = JSONObject(auth.exchange(ip, "/auth/challenge", request.toString()).body)
        val serverNonce = c.getString("nonce")
        val transcript = "ft1:100.64.0.8:${phone.public.encoded.b64()}:$key:$clientNonce:$serverNonce"
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initVerify(phone.public)
            update("phone:$transcript".toByteArray())
            assertTrue(verify(c.getString("signature").decode64()))
            initSign(desktop.private)
            update("desktop:$transcript".toByteArray())
            sign().b64()
        }
        return JSONObject().put("nonce", serverNonce).put("signature", signature).toString()
    }

    @Test fun ticketsAreShortLivedAndBoundToTheTrustedComputer() {
        val computer = Computer(ip, "test", desktop.public.encoded.b64())
        trusted.add(computer)
        val signed = signChallenge()
        val token = "Bearer " + JSONObject(auth.exchange(ip, "/auth/token", signed).body).getString("token")
        assertEquals(403, auth.exchange(ip, "/auth/token", signed).status)
        assertSame(computer, auth.authorize(ip, token))
        assertNull(auth.authorize("100.64.0.1", token))
        now = 3600000
        assertNull(auth.authorize(ip, token))
        val renewed = "Bearer " + JSONObject(auth.exchange(ip, "/auth/token", signChallenge()).body).getString("token")
        assertSame(computer, auth.authorize(ip, renewed))
        val pending = signChallenge()
        trusted.clear()
        assertNull(auth.authorize(ip, renewed))
        assertEquals(403, auth.exchange(ip, "/auth/token", pending).status)
    }

    @Test fun oneShotTokenRetirementDoesNotInvalidateOtherClients() {
        val device = Computer(ip, "test", desktop.public.encoded.b64())
        trusted.add(device)
        fun issue() = "Bearer " + JSONObject(auth.exchange(ip, "/auth/token", signChallenge()).body).getString("token")
        val adapter = issue()
        val cli = issue()
        auth.retire(device, cli)
        assertNull(auth.authorize(ip, cli))
        assertSame(device, auth.authorize(ip, adapter))
    }

    @Test fun staleAndAlteredChallengesFail() {
        trusted.add(Computer(ip, "test", desktop.public.encoded.b64()))
        val stale = signChallenge()
        now = 30000
        assertEquals(403, auth.exchange(ip, "/auth/token", stale).status)
        val fake = JSONObject(signChallenge()).put("signature", nonce())
        assertEquals(403, auth.exchange(ip, "/auth/token", fake.toString()).status)
    }
}
