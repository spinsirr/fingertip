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

class PhoneRpcTest {
    private val calls = mutableListOf<String>()
    private val ended = mutableListOf<String>()
    private val command: Command = { controller, name, _ ->
        calls.add("$controller/$name")
        when (name) {
            "ui_tree" -> Protocol.okResult(JSONObject().put("tree", "locked=yes"))
            "screenshot" -> Protocol.okResult(JSONObject().put("jpeg", "AAAA"))
            else -> Protocol.errorResult(ErrorCode.LOCKED, "The phone is locked.")
        }
    }
    private val rpc = PhoneRpc(command)
    private fun request(method: String, args: String = "{}") =
        """{"jsonrpc":"2.0","id":"test","method":"$method","params":$args}"""
    private suspend fun send(body: String) = rpc.handle(body) { ended.add(it) }
    private suspend fun call(name: String, args: String = "{}") = JSONObject(send(request(name, args)).body)

    @Test fun directCallsShareOnlyTheRpcController() = runBlocking {
        assertTrue(call("status").getJSONObject("result").getBoolean("connected"))
        assertTrue(calls.isEmpty())
        val tree = call("ui_tree", """{"bounds":true}""")
        assertEquals("test", tree.getString("id"))
        assertEquals("locked=yes", tree.getJSONObject("result").getString("tree"))
        val error = call("tap", """{"id":12}""").getJSONObject("error")
        assertEquals(-32000, error.getInt("code"))
        assertEquals("locked", error.getJSONObject("data").getString("code"))
        assertEquals("AAAA", call("screenshot").getJSONObject("result").getString("jpeg"))
        assertEquals(listOf("rpc/ui_tree", "rpc/tap", "rpc/screenshot"), calls)
        call("release")
        assertEquals(listOf("rpc"), ended)
    }

    @Test fun malformedRequestsAndNotificationsCannotAct() = runBlocking {
        for (method in listOf("tools/call", "initialize", "phone_tap", "pair")) {
            assertEquals(-32601, call(method).getJSONObject("error").getInt("code"))
        }
        for (args in listOf("[]", "null", """{"id":true}""", """{"x":4}""", """{"id":0,"controller":"abc"}""")) {
            assertEquals(-32602, call("tap", args).getJSONObject("error").getInt("code"))
        }
        assertEquals(-32602, call("release", """{"controller":"other"}""").getJSONObject("error").getInt("code"))
        assertEquals(400, send(request("ui_tree") + "{}").status)
        assertEquals(400, send("[".repeat(5000) + "]".repeat(5000)).status)
        assertNotNull(parseRequest(JSONObject().put("text", "[{#/'\"".repeat(100)).toString()))
        assertEquals(400, send("[" + request("ui_tree") + "]").status)
        assertEquals(400, send(request("ui_tree").replace("\"test\"", "null")).status)
        assertEquals(202, send("""{"jsonrpc":"2.0","method":"tap","params":{"id":2}}""").status)
        assertTrue(calls.isEmpty())
        assertTrue(ended.isEmpty())
    }

    @Test fun mcpAdaptsTheSameSchemasAndIsolatesControl() = runBlocking {
        val mcp = McpEndpoint(rpc)
        val key = mcp.handle("POST", null, null, request("initialize", """{"protocolVersion":"2025-11-25"}""")).session!!
        suspend fun mcpCall(method: String, params: String = "{}") =
            JSONObject(mcp.handle("POST", key, null, request(method, params)).body).getJSONObject("result")
        val tools = call("tools").getJSONObject("result").getJSONArray("tools")
        val adapted = mcpCall("tools/list").getJSONArray("tools")
        assertEquals(tools.length(), adapted.length())
        for (i in 0 until tools.length()) {
            val tool = tools.getJSONObject(i)
            val other = adapted.getJSONObject(i)
            assertEquals("phone_" + tool.getString("name"), other.getString("name"))
            assertEquals(tool.getJSONObject("inputSchema").toString(), other.getJSONObject("inputSchema").toString())
        }
        call("ui_tree")
        val result = mcpCall("tools/call", """{"name":"phone_ui_tree"}""")
        assertEquals("locked=yes", result.getJSONArray("content").getJSONObject(0).getString("text"))
        assertEquals(listOf("rpc/ui_tree", "$key/ui_tree"), calls)
        call("release")
        assertEquals(listOf("rpc"), ended)
        assertEquals(200, mcp.handle("POST", key, null, request("ping")).status)
    }

    @Test fun httpChecksAuthAndSeparatesRoutesBeforeDispatch() = runBlocking {
        val running = AtomicBoolean(true)
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val http = McpHttp(server, "127.0.0.1", "example", running::get, null, { ended.add(it) }, command)
            val job = launch(Dispatchers.IO) { http.serve() }
            fun post(path: String, token: String = "example", extra: String = "", body: String = request("ui_tree")) =
                Socket("127.0.0.1", server.localPort).use { socket ->
                    socket.soTimeout = 3000
                    val headers = "POST $path HTTP/1.1\r\nHost: 127.0.0.1:${server.localPort}\r\nAuthorization: Bearer $token\r\n" +
                        "Content-Type: application/json\r\n${extra}Content-Length: ${body.toByteArray().size}\r\n\r\n"
                    socket.getOutputStream().write((headers + body).toByteArray())
                    socket.getInputStream().bufferedReader().readText()
                }
            try {
                assertTrue(post("/rpc", token = "wrong").startsWith("HTTP/1.1 401"))
                assertTrue(post("/rpc", extra = "Origin: https://example.org\r\n").startsWith("HTTP/1.1 403"))
                assertTrue(post("/rpc", extra = "Mcp-Session-Id: anything\r\n").startsWith("HTTP/1.1 400"))
                assertTrue(post("/mcp").startsWith("HTTP/1.1 400"))
                assertTrue(post("/rpc?x").startsWith("HTTP/1.1 404"))
                val response = post("/rpc")
                assertTrue(response.contains("locked=yes"))
                assertFalse(response.contains("Mcp-Session-Id"))
                assertTrue(post("/rpc", body = request("release")).startsWith("HTTP/1.1 200"))
            } finally {
                running.set(false)
                job.join()
            }
            assertEquals(listOf("rpc/ui_tree"), calls)
            assertEquals(listOf("rpc"), ended)
        }
    }
}
