package dev.fingertip.mcp

import dev.fingertip.data.ErrorCode
import dev.fingertip.data.Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

class McpTest {
    private val calls = mutableListOf<String>()
    private val endpoint = McpEndpoint { session, name, _ ->
        calls.add("$session/$name")
        when (name) {
            "ui_tree" -> Protocol.okResult(JSONObject().put("tree", "locked=yes\ntime=10:35"))
            "screenshot" -> Protocol.okResult(JSONObject().put("jpeg", "AAAA").put("width", 128))
            else -> Protocol.errorResult(ErrorCode.LOCKED, "The phone is locked.")
        }
    }
    private val init = """{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}"""
    private suspend fun start() = endpoint.handle("POST", null, null, init).session!!
    private suspend fun call(key: String, name: String, args: String = "{}"): JSONObject {
        val body = """{"jsonrpc":"2.0","id":"x","method":"tools/call","params":{"name":"phone_$name","arguments":$args}}"""
        return JSONObject(endpoint.handle("POST", key, null, body).body)
    }

    @Test fun requiresSessionAndRevokesIt() = runBlocking {
        val key = start()
        val list = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""
        assertEquals(400, endpoint.handle("POST", null, null, list).status)
        assertEquals(400, endpoint.handle("POST", key, "unknown", list).status)
        val reply = endpoint.handle("POST", key, null, list)
        assertEquals(10, JSONObject(reply.body).getJSONObject("result").getJSONArray("tools").length())
        assertEquals(405, endpoint.handle("GET", key, null, "").status)
        assertEquals(204, endpoint.handle("DELETE", key, null, "").status)
        assertEquals(404, endpoint.handle("POST", key, null, list).status)
    }

    @Test fun validatesBeforeDispatch() = runBlocking {
        val key = start()
        for ((name, args) in listOf(
            "pair" to "{}", "unpair" to "{}", "tap" to """{"x":7}""", "tap" to """{"id":2,"text":"ok"}""",
            "ui_tree" to """{"controller":"other"}""", "type" to """{"text":23}""", "key" to """{"key":"power"}""",
            "screenshot" to """{"maxSide":9000}""", "swipe" to "{}", "tap" to """{"id":-1}""",
        )) assertEquals(-32602, call(key, name, args).getJSONObject("error").getInt("code"))
        val notification = """{"jsonrpc":"2.0","method":"tools/call","params":{"name":"phone_ui_tree"}}"""
        assertEquals(202, endpoint.handle("POST", key, null, notification).status)
        assertTrue(calls.isEmpty())
    }

    @Test fun preservesControllerAndLockDecisions() = runBlocking {
        val key = start()
        val summary = call(key, "ui_tree").getJSONObject("result").getJSONArray("content")
        assertEquals("locked=yes\ntime=10:35", summary.getJSONObject(0).getString("text"))
        val blocked = call(key, "tap", """{"id":1}""").getJSONObject("result")
        assertTrue(blocked.getBoolean("isError"))
        assertTrue(blocked.toString().contains("locked:"))
        assertEquals(listOf("$key/ui_tree", "$key/tap"), calls)
        assertNotEquals(key, start())
    }

    @Test fun separatesImageFromText() = runBlocking {
        val content = call(start(), "screenshot").getJSONObject("result").getJSONArray("content")
        assertFalse(content.getJSONObject(0).getString("text").contains("AAAA"))
        assertEquals("image/jpeg", content.getJSONObject(1).getString("mimeType"))
    }

    @Test fun rejectsAnotherPeerBeforeReadingHttp() = runBlocking {
        val listening = AtomicBoolean(true)
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val http = McpHttp(server, "100.64.0.9", "example", listening::get) { _, _, _ -> error("unexpected tool") }
            val job = launch(Dispatchers.IO) { http.serve() }
            try {
                Socket("127.0.0.1", server.localPort).use { socket ->
                    socket.soTimeout = 3000
                    assertEquals(-1, socket.getInputStream().read())
                }
            } finally {
                listening.set(false)
                job.join()
            }
        }
    }

    @Test fun authenticatesHttpBeforeOpeningSession() = runBlocking {
        val listening = AtomicBoolean(true)
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val http = McpHttp(server, "127.0.0.1", "example", listening::get) { _, _, _ -> error("unexpected tool") }
            val job = launch(Dispatchers.IO) { http.serve() }
            val host = "127.0.0.1:${server.localPort}"
            fun post(token: String = "example", authority: String = host, extra: String = "", size: Int = init.length): String =
                Socket("127.0.0.1", server.localPort).use { socket ->
                    socket.soTimeout = 3000
                    val request = "POST /mcp HTTP/1.1\r\nHost: $authority\r\nAuthorization: Bearer $token\r\n" +
                        "Content-Type: application/json\r\n${extra}Content-Length: $size\r\n\r\n$init"
                    socket.getOutputStream().write(request.toByteArray())
                    socket.getInputStream().bufferedReader().readText()
                }
            try {
                assertTrue(post(token = "wrong").startsWith("HTTP/1.1 401"))
                assertTrue(post(authority = "other").startsWith("HTTP/1.1 403"))
                assertTrue(post(extra = "Origin: https://example.org\r\n").startsWith("HTTP/1.1 403"))
                assertTrue(post(extra = "Authorization: Bearer example\r\n").startsWith("HTTP/1.1 400"))
                assertTrue(post(size = 999999).startsWith("HTTP/1.1 413"))
                assertTrue(post().contains("Mcp-Session-Id: "))
            } finally {
                listening.set(false)
                job.join()
            }
        }
    }
}
