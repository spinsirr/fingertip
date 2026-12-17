package dev.fingertip.mcp

import dev.fingertip.data.Tailnet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** One bounded HTTP/1.1 request per connection. No browser clients, redirects or URL credentials. */
internal class McpHttp(
    private val server: ServerSocket,
    private val peer: String?,
    token: String?,
    private val valid: () -> Boolean,
    private val auth: PairAuth?,
    private val onEnd: suspend (String) -> Unit,
    private val command: Command,
) {
    constructor(server: ServerSocket, peer: String, token: String, valid: () -> Boolean, command: Command) :
        this(server, peer, token, valid, null, {}, command)

    private val host = server.inetAddress.hostAddress + ":" + server.localPort
    private val credential = "Bearer $token".toByteArray()
    private class Endpoints(command: Command) {
        val rpc = PhoneRpc(command)
        val mcp = McpEndpoint(rpc)
    }

    private val manual = Endpoints(command)
    private val endpoints = mutableMapOf<Computer, Endpoints>()

    private fun accepts(ip: String) = if (auth == null) ip == peer else Tailnet.isTailAddress(ip) && auth.accepts(ip)

    suspend fun serve() = withContext(Dispatchers.IO) {
        val slots = Semaphore(4)
        server.soTimeout = 1000
        coroutineScope {
            while (isActive && valid()) {
                val socket = try {
                    server.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                }
                if (!accepts(socket.inetAddress.hostAddress.orEmpty()) || !slots.tryAcquire()) {
                    socket.close()
                    continue
                }
                launch {
                    try {
                        respond(socket)
                    } catch (_: IOException) {
                        // Closed connection or incomplete request. Never log headers or content.
                    }
                }.invokeOnCompletion {
                    slots.release()
                    runCatching { socket.close() }
                }
            }
            coroutineContext.cancelChildren()
        }
    }

    private suspend fun respond(socket: Socket) {
        val input = socket.source().buffer()
        input.timeout().deadline(6, TimeUnit.SECONDS)
        val reply = try {
            request(input, socket.inetAddress.hostAddress.orEmpty())
        } catch (_: IOException) {
            Reply(400)
        }
        if (!valid()) return
        val out = socket.sink().buffer()
        out.timeout().deadline(10, TimeUnit.SECONDS)
        val data = reply.body.toByteArray()
        out.writeUtf8("HTTP/1.1 ${reply.status} \r\nConnection: close\r\nCache-Control: no-store\r\n")
        if (reply.status == 405) out.writeUtf8("Allow: ${reply.allow}\r\n")
        if (reply.status == 401) out.writeUtf8("WWW-Authenticate: Bearer\r\n")
        reply.session?.let { out.writeUtf8("Mcp-Session-Id: $it\r\n") }
        if (reply.status != 204) out.writeUtf8("Content-Type: application/json\r\nContent-Length: ${data.size}\r\n")
        out.writeUtf8("\r\n").write(data).flush()
    }

    private suspend fun request(input: BufferedSource, ip: String): Reply {
        val line = input.readUtf8LineStrict(256).split(' ')
        if (line.size != 3 || line[2] != "HTTP/1.1") return Reply(404)
        val path = line[1]
        if (path != "/mcp" && path != "/rpc" && (auth == null || line[0] != "POST" || path !in AUTH_PATHS)) return Reply(404)
        val headers = mutableMapOf<String, String>()
        var remaining = 16384L
        while (remaining > 0) {
            val field = input.readUtf8LineStrict(remaining)
            if (field.isEmpty()) break
            remaining -= field.toByteArray().size + 2
            val key = field.substringBefore(':').lowercase()
            if (!field.contains(':') || !HEADER.matches(key) || key in headers) return Reply(400)
            headers[key] = field.substringAfter(':').trim()
        }
        if (remaining <= 0 || "transfer-encoding" in headers || "content-encoding" in headers) return Reply(400)
        if (headers["host"] != host || "origin" in headers || !valid()) return Reply(403)
        if (auth == null && !MessageDigest.isEqual(credential, headers["authorization"].orEmpty().toByteArray())) {
            return Reply(401)
        }
        val body = if (line[0] == "POST") {
            if (!headers["content-type"].orEmpty().substringBefore(';').trim().equals("application/json", true)) return Reply(415)
            val size = headers["content-length"]?.toLongOrNull() ?: return Reply(411)
            if (size !in 1L..65536L) return Reply(413)
            input.readUtf8(size)
        } else ""
        if (!valid()) return Reply(403)
        suspend fun run(endpoint: Endpoints, prefix: String = ""): Reply {
            if (path == "/rpc") {
                if (line[0] != "POST") return Reply(405, allow = "POST")
                if ("mcp-session-id" in headers || "mcp-protocol-version" in headers) return Reply(400)
                return endpoint.rpc.handle(body) { onEnd(prefix + it) }
            }
            val session = headers["mcp-session-id"]
            val result = endpoint.mcp.handle(line[0], session, headers["mcp-protocol-version"], body)
            if (line[0] == "DELETE" && session != null && result.status == 204) onEnd(prefix + session)
            return result
        }
        if (auth == null) return run(manual)
        if (path in AUTH_PATHS) return auth.exchange(ip, path, body)
        val device = auth.authorize(ip, headers["authorization"]) ?: return Reply(401)
        val endpoint = synchronized(endpoints) {
            endpoints.keys.removeAll { !auth.trusts(it) }
            endpoints.getOrPut(device) {
                Endpoints { session, name, args ->
                    if (!auth.trusts(device)) throw IOException()
                    command(device.key + ":" + session, name, args)
                }
            }
        }
        val result = run(endpoint, device.key + ":")
        val done = path == "/rpc" || (result.status == 204 && line[0] == "DELETE")
        if (done && headers["fingertip-retire-token"] == "1") auth.retire(device, headers.getValue("authorization"))
        return if (auth.trusts(device)) result else Reply(401)
    }

    private companion object {
        val AUTH_PATHS = setOf("/pair/start", "/pair/finish", "/auth/challenge", "/auth/token")
        val HEADER = Regex("[a-z0-9-]+")
    }
}
