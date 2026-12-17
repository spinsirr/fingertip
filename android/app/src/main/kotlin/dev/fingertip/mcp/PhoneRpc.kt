package dev.fingertip.mcp

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal data class Reply(val status: Int, val body: String = "", val session: String? = null, val allow: String = "POST, DELETE")

internal typealias Command = suspend (controller: String, name: String, args: JSONObject) -> JSONObject

internal fun result(id: Any, value: JSONObject) = Reply(200, envelope(id).put("result", value).toString())
internal fun error(id: Any?, code: Int, message: String, status: Int = 200, reason: String? = null): Reply {
    val detail = JSONObject().put("code", code).put("message", message)
    if (reason != null) detail.put("data", JSONObject().put("code", reason))
    return Reply(status, envelope(id).put("error", detail).toString())
}

private fun envelope(id: Any?) = JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL)

// Android's recursive JSON parser has no built-in depth limit. Ignore delimiters in quoted text.
internal fun parseRequest(body: String): Any? {
    var depth = 0
    var quote: Char? = null
    var escaped = false
    for (ch in body) {
        if (escaped) escaped = false
        else if (quote != null) {
            if (ch == '\\') escaped = true else if (ch == quote) quote = null
        } else when (ch) {
            '"', '\'' -> quote = ch
            '{', '[' -> if (++depth > 32) return null
            '}', ']' -> if (--depth < 0) return null
            '/', '#' -> return null // Android also accepts non-JSON comments.
        }
    }
    if (quote != null || depth != 0) return null
    return try {
        val input = JSONTokener(body)
        input.nextValue().takeIf { input.nextClean() == 0.toChar() }
    } catch (_: JSONException) {
        null
    }
}

internal sealed interface Outcome {
    class Success(val data: JSONObject) : Outcome
    class Failure(val code: Int, val message: String, val reason: String? = null) : Outcome
}

/** One per authenticated computer and listener. MCP supplies its own isolated controller IDs. */
internal class PhoneRpc(private val command: Command) {
    fun list(prefix: String = "") = JSONObject().put("tools", JSONArray(tools.map { it.schema(prefix) }))

    suspend fun call(controller: String, method: String, args: JSONObject?): Outcome {
        val tool = tools.find { it.name == method } ?: return Outcome.Failure(-32601, "Method not found")
        if (args == null || !tool.valid(args)) return Outcome.Failure(-32602, "Invalid tool arguments")
        if (method == "status") return Outcome.Success(JSONObject().put("connected", true))
        val reply = command(controller, method, args)
        return if (reply.getBoolean("ok")) Outcome.Success(reply.getJSONObject("data"))
        else Outcome.Failure(-32000, reply.getString("error"), reply.getString("code"))
    }

    /** Only an explicit request with an ID can operate the phone. No batches or positional arguments. */
    suspend fun handle(body: String, release: suspend (String) -> Unit): Reply {
        val request = parseRequest(body) ?: return error(null, -32700, "Parse error", 400)
        if (request !is JSONObject) return error(null, -32600, "Invalid request", 400)
        val id = request.opt("id")
        val method = request.opt("method")
        if (request.opt("jsonrpc") != "2.0" || method !is String ||
            (id != null && id !is String && id !is Number)) return error(null, -32600, "Invalid request", 400)
        if (id == null) return Reply(202)
        val args = if (request.has("params")) request.optJSONObject("params") else JSONObject()
        if (method == "tools" || method == "release") {
            if (args == null || args.length() != 0) return error(id, -32602, "Expected empty params")
            if (method == "tools") return result(id, list())
            release(CONTROLLER)
            return result(id, JSONObject())
        }
        return when (val output = call(CONTROLLER, method, args)) {
            is Outcome.Success -> result(id, output.data)
            is Outcome.Failure -> error(id, output.code, output.message, reason = output.reason)
        }
    }

    // McpHttp adds the authenticated computer key. MCP session IDs are UUIDs.
    companion object { const val CONTROLLER = "rpc" }
}

private enum class Field(val type: String, val choices: List<String> = emptyList()) {
    Text("string"), Flag("boolean"), Index("integer"), Pixel("integer"), Duration("integer"), Size("integer"),
    Direction("string", listOf("up", "down", "left", "right")), Key("string", listOf("home", "back"));

    fun accepts(value: Any?) = when (this) {
        Text -> value is String && value.length <= 8192
        Flag -> value is Boolean
        Index -> value is Int && value >= 0
        Pixel -> value is Int && value in 0..32767
        Duration -> value is Int && value in 1..5000
        Size -> value is Int && value in 1..2048
        Direction, Key -> value is String && value in choices
    }
}

private class Tool(
    val name: String,
    val description: String,
    val fields: Map<String, Field> = emptyMap(),
    val required: List<String> = emptyList(),
    val readOnly: Boolean = false,
) {
    fun schema(prefix: String): JSONObject {
        val properties = JSONObject()
        for ((key, field) in fields) {
            val rule = JSONObject().put("type", field.type)
            if (field.choices.isNotEmpty()) rule.put("enum", JSONArray(field.choices))
            properties.put(key, rule)
        }
        return JSONObject().put("name", prefix + name).put("description", description)
            .put("inputSchema", JSONObject().put("type", "object").put("properties", properties)
                .put("required", JSONArray(required)).put("additionalProperties", false))
            .put("annotations", JSONObject().put("readOnlyHint", readOnly)
                .put("destructiveHint", !readOnly).put("openWorldHint", !readOnly))
    }

    fun valid(args: JSONObject): Boolean {
        if (!required.all(args::has)) return false
        for (key in args.keys()) if (fields[key]?.accepts(args.opt(key)) != true) return false
        if (name == "tap") return args.has("x") == args.has("y") && listOf("text", "id", "x").count(args::has) == 1
        return true
    }
}

private val tools = listOf(
    Tool("status", "Check this phone connection without reading the screen.", readOnly = true),
    Tool("list_apps", "List only apps allowed on the unlocked phone.", readOnly = true),
    Tool("ui_tree", "Read the allowed screen, optionally with bounds. Locked phones return only a summary. Never unlock.",
        mapOf("bounds" to Field.Flag), readOnly = true),
    Tool("screenshot", "Capture an allowed app on Android 14+. The owner approves screenshots for this session. Optional node marks and maxSide up to 2048.",
        mapOf("marks" to Field.Flag, "maxSide" to Field.Size), readOnly = true),
    Tool("launch", "Open an allowed package from the allowed app list.", mapOf("package" to Field.Text), listOf("package")),
    Tool("key", "Press Back or Home.", mapOf("key" to Field.Key), listOf("key")),
    Tool("type", "Replace text in a focused or specified editable field. Never type credentials, codes or payment details.",
        mapOf("text" to Field.Text, "nodeId" to Field.Index), listOf("text")),
    Tool("tap", "Tap by latest node id, visible text, or x and y in screen pixels. Use exactly one target. Stop if declined.",
        mapOf("id" to Field.Index, "text" to Field.Text, "x" to Field.Pixel, "y" to Field.Pixel,
            "long" to Field.Flag, "ms" to Field.Duration)),
    Tool("scroll", "Scroll a list in an allowed app, optionally until text appears.",
        mapOf("direction" to Field.Direction, "id" to Field.Index, "untilText" to Field.Text), listOf("direction")),
    Tool("swipe", "Swipe between screen pixels. Some gestures require approval on the phone.",
        mapOf("x1" to Field.Pixel, "x2" to Field.Pixel, "y1" to Field.Pixel, "y2" to Field.Pixel, "ms" to Field.Duration),
        listOf("x1", "y1", "x2", "y2")),
)
