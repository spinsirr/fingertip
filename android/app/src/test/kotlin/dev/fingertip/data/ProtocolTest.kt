package dev.fingertip.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Assert.assertThrows
import org.junit.Test

class ProtocolTest {
    @Test
    fun authReplyUsesHmacOfNonceKeyedWithDecodedSecret() {
        // Deterministic test vector, bytes 0 through 31.
        val secret = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { it.toByte() })
        val pairing = Pairing("ws://100.64.0.1:8765/ws", "dev-1", secret, "Mac")
        val nonce = "A".repeat(43)
        val dns = "mac.test.ts.net"
        val exchange = Protocol.authenticate(pairing, nonce, dns)
        val auth = exchange.message
        assertEquals("auth", auth.getString("type"))
        assertEquals("dev-1", auth.getString("deviceId"))
        assertEquals(EXPECTED_MAC, auth.getString("mac"))
        val proof = Protocol.hmacHex(secret, "ready:${auth.getString("phoneNonce")}:$nonce:$dns")
        val ready = JSONObject().put("proof", proof)
        assertFalse(exchange.accepts(JSONObject()))
        assertTrue(exchange.accepts(ready))
        assertFalse(Protocol.authenticate(pairing, nonce, dns).accepts(ready))
        assertThrows(ProtocolException::class.java) { Protocol.authenticate(pairing, "ready:$nonce", dns) }
    }

    @Test
    fun parsesQrPayload() {
        val qr = Protocol.parseQr(
            """{"v":2,"url":"ws://100.64.0.8:8765/ws","token":"tok_-1","name":"Mac","dnsName":"mac.test.ts.net"}""",
        )
        assertEquals(QrPayload("ws://100.64.0.8:8765/ws", "tok_-1", "Mac", "mac.test.ts.net"), qr)
    }

    @Test
    fun rejectsBadQrPayloads() {
        val bad = listOf(
            "not json",
            """{"v":2,"url":"ws://100.64.0.8:8765/ws","token":"t","name":"Mac"}""",
            """{"v":1,"url":"ws://h/ws","token":"t","name":"n"}""",
            """{"v":2,"url":"http://h/ws","token":"t","name":"n"}""",
            """{"v":2,"url":"ws://h/ws","name":"n"}""",
            """{"v":2,"url":"ws://h/ws","token":"t","name":""}""",
        )
        for (text in bad) {
            assertThrows(text, ProtocolException::class.java) { Protocol.parseQr(text) }
        }
    }

    private companion object {
        const val EXPECTED_MAC = "9fc0339790791953ca3e3b148c7f58bbf3fb62e6795604678b52df91a78e6e4d"
    }
}
