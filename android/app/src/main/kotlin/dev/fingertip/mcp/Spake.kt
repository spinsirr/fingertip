package dev.fingertip.mcp

import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.util.encoders.Hex
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal fun ByteArray.b64() = Base64.getUrlEncoder().withoutPadding().encodeToString(this)
internal fun String.decode64() = Base64.getUrlDecoder().decode(this).also { require(it.b64() == this) }
internal val random = SecureRandom()
internal fun nonce() = ByteArray(24).also(random::nextBytes).b64()

/** RFC 9382 SPAKE2-P256-SHA256-HKDF-HMAC. Android is B. Points are uncompressed on the wire. */
internal object Spake {
    private val params = CustomNamedCurves.getByName("secp256r1")
    private val m = params.curve.decodePoint(Hex.decode("02886e2f97ace46e55ba9dd7242579f2993b64e16ef3dcab95afd497333d8fa12f"))
    private val n = params.curve.decodePoint(Hex.decode("03d8bbd6c639c62937b04d997f38c3770719c629d7014d49a24b4f98baa1292b49"))
    class Proof(val point: ByteArray, val client: ByteArray, val phone: ByteArray)

    fun respond(code: String, a: String, b: String, point: ByteArray): Proof {
        val spec = PBEKeySpec(code.toCharArray(), "Fingertip-SPAKE2-v1".toByteArray(), 100_000, 384)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val w = BigInteger(1, bytes).mod(params.n)
        val y = org.bouncycastle.util.BigIntegers.createRandomInRange(BigInteger.ONE, params.n - BigInteger.ONE, random)
        return calculate(a, b, point, w, y)
    }

    internal fun calculate(a: String, b: String, point: ByteArray, w: BigInteger, y: BigInteger): Proof {
        require(point.size == 65 && point[0].toInt() == 4 && w.signum() > 0)
        val peer = params.curve.decodePoint(point).subtract(m.multiply(w))
        require(!peer.isInfinity)
        val own = params.g.multiply(y).add(n.multiply(w))
        require(!own.isInfinity)
        val public = own.getEncoded(false)
        val shared = peer.multiply(y).getEncoded(false)
        val scalar = org.bouncycastle.util.BigIntegers.asUnsignedByteArray(32, w)
        val parts = listOf(a.toByteArray(), b.toByteArray(), point, public, shared, scalar)
        val buffer = ByteBuffer.allocate(parts.sumOf { 8 + it.size }).order(ByteOrder.LITTLE_ENDIAN)
        parts.forEach { buffer.putLong(it.size.toLong()).put(it) }
        val transcript = buffer.array()
        val ka = MessageDigest.getInstance("SHA-256").digest(transcript).copyOfRange(16, 32)
        // HKDF-SHA256 without salt, one 32-byte output block.
        val keys = hmac(hmac(ByteArray(32), ka), "ConfirmationKeys".toByteArray() + 1.toByte())
        return Proof(public, hmac(keys.copyOfRange(0, 16), transcript), hmac(keys.copyOfRange(16, 32), transcript))
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }
}
