package dev.fingertip.mcp

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.fingertip.data.Tailnet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec

internal object TrustedComputers {
    private const val ALIAS = "fingertip-mcp-v1"
    private lateinit var prefs: SharedPreferences
    private val records = MutableStateFlow<List<Computer>>(emptyList())
    val devices = records.asStateFlow()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("mcp-computers-v1", Context.MODE_PRIVATE)
        val saved = runCatching { JSONArray(prefs.getString("peers", "[]")) }.getOrDefault(JSONArray())
        records.value = (0 until saved.length()).mapNotNull { index ->
            runCatching {
                val item = saved.getJSONObject(index)
                val ip = item.getString("ip")
                require(Tailnet.isTailAddress(ip))
                Computer(ip, item.getString("name"), item.getString("key"))
            }.getOrNull()
        }
    }

    fun phoneKey(): KeyPair {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getEntry(ALIAS, null) as? KeyStore.PrivateKeyEntry
        if (existing != null) return KeyPair(existing.certificate.publicKey, existing.privateKey)
        return KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
            initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build())
            generateKeyPair()
        }
    }

    @Synchronized fun save(device: Computer) {
        require(Tailnet.isTailAddress(device.ip))
        val next = records.value.filterNot { it.ip == device.ip || it.key == device.key } + device
        require(next.size <= 16)
        store(next)
    }

    @Synchronized fun revoke(device: Computer) = store(records.value - device)

    private fun store(next: List<Computer>) {
        val data = JSONArray()
        for (device in next) data.put(JSONObject().put("ip", device.ip).put("name", device.name).put("key", device.key))
        check(prefs.edit().putString("peers", data.toString()).commit())
        records.value = next
    }
}
