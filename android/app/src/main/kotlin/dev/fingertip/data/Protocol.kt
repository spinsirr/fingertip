package dev.fingertip.data

import org.json.JSONObject

class ProtocolException(message: String) : Exception(message)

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
    fun okResult(data: JSONObject): JSONObject = JSONObject().put("ok", true).put("data", data)

    fun errorResult(code: ErrorCode, error: String): JSONObject =
        JSONObject().put("ok", false).put("code", code.wire).put("error", error)

    fun requireString(json: JSONObject, key: String): String {
        val value = json.opt(key)
        if (value !is String || value.isEmpty()) throw ProtocolException("missing string field \"$key\"")
        return value
    }
}
