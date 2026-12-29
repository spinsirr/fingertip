package dev.fingertip.service

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import dev.fingertip.data.ErrorCode
import java.text.Normalizer

internal fun sensitive(): Nothing =
    throw CommandException(ErrorCode.SENSITIVE, "This screen or action needs the phone owner.")

internal object ScreenPrivacy {
    private val secret = Regex(
        """password|passcode|passphrase|one[ -]?time|verification[ -]?code|security[ -]?code|login[ -]?code|auth[ -]?code|authenticator|""" +
            """api[ _-]?key|access[ _-]?token|private key|secret key|recovery phrase|\b(otp|mfa|2fa|pin|cvv|cvc|ssn)\b|""" +
            """\b(pay|payment|payments|checkout|purchase|buy|transfer|wire funds|place order)\b|""" +
            """credit card|debit card|card number|bank account|social security|passport|medical record|patient id|""" +
            """密码|口令|验证码|校验码|动态码|安全码|密钥|助记词|身份证|护照|病历|银行卡|信用卡|付款|支付|转账|汇款|购买|下单|结算|收银台|充值|提现|扫码付|收款|""" +
            """(?:sk-|ghp_|AKIA)[a-z0-9_-]{12,}""",
        RegexOption.IGNORE_CASE,
    )
    private val digits = Regex("""\p{Nd}(?:[ .-]?\p{Nd}){3,}""")
    private val date = Regex("""(?<!\p{Nd})(?:\d{4}[-./]\d{1,2}[-./]\d{1,2}|\d{1,2}[-./]\d{1,2}[-./]\d{4})(?!\p{Nd})""")
    private val codeLabel = Regex("""(?<!zip )(?<!postal )\bcode\b|登录码|认证码""", RegexOption.IGNORE_CASE)
    private val formatChars = Regex("""\p{Cf}""")
    private val risky = Regex(
        """\b(accept|agree|allow|authorize|grant|send|delete|remove|submit|erase|discard|post|publish|share|upload|trash|clear|sign out|uninstall)\b|""" +
            """允许|发送|发出|删除|移除|提交|清空|发布|分享|转发|上传|卸载|注销|丢弃|清除|同意|授权""",
        RegexOption.IGNORE_CASE,
    )
    private val wordBoundary = Regex("""(?<=[a-z])(?=[A-Z])|_""")
    private val generic = Regex(
        """\b(ok|yes|confirm|done|continue|apply|save)\b|完成|保存|继续|确认|确定""",
        RegexOption.IGNORE_CASE,
    )

    fun maskFields(image: Bitmap, window: Rect, fields: List<Bounds>) {
        if (image.width != window.width() || image.height != window.height()) {
            throw CommandException(ErrorCode.SENSITIVE, "The screenshot does not match the app window.")
        }
        val canvas = Canvas(image)
        canvas.translate(-window.left.toFloat(), -window.top.toFloat())
        val paint = Paint().apply { color = Color.BLACK }
        for (field in fields) {
            val rect = Rect(field.left, field.top, field.right, field.bottom)
            if (rect.isEmpty || !window.contains(rect)) {
                throw CommandException(ErrorCode.SENSITIVE, "The app does not report a usable field position.")
            }
            canvas.drawRect(rect, paint)
        }
    }

    fun restricted(value: CharSequence?): Boolean = restrictedText(value, locked = false)

    private fun restrictedText(value: CharSequence?, locked: Boolean): Boolean {
        if (value.isNullOrBlank()) return false
        if (value.length > 4096) return true
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).replace(formatChars, "")
        if (!locked && normalized.trim() == "支付宝") return false
        if (secret.containsMatchIn(normalized)) return true
        if (!digits.containsMatchIn(normalized)) return false
        if (locked || codeLabel.containsMatchIn(normalized)) return true
        // A short number in a label can be a year, a model or a ZIP. Bare and grouped codes stay private.
        val label = normalized.replace(date, " ")
        return digits.findAll(label).any { it.value.length > 5 || !it.value.all(Char::isDigit) || label.none(Char::isLetter) }
    }

    fun restricted(node: AccessibilityNodeInfo): Boolean {
        val variation = node.inputType and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION)
        return node.isPassword ||
            (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive) ||
            variation == (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) ||
            variation == (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) ||
            variation == (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) ||
            variation == (InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD) ||
            restricted(node.text) || restricted(node.contentDescription) || restricted(node.hintText) ||
            restricted(node.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' '))
    }

    private fun UiNode.riskyTarget() =
        listOfNotNull(text, desc, hint).any { risky.containsMatchIn(it) }

    fun confirmTap(label: String, nodes: List<UiNode>): Boolean {
        val words = label.replace(wordBoundary, " ")
        if (risky.containsMatchIn(words)) return true
        return (label.isBlank() || generic.containsMatchIn(words)) && nodes.any { it.riskyTarget() }
    }

    fun confirmAt(nodes: List<UiNode>, x: Int, y: Int, resource: (UiNode) -> String? = { null }): Boolean {
        val hits = nodes.filter { x in it.bounds.left until it.bounds.right && y in it.bounds.top until it.bounds.bottom }
        val label = hits.flatMap { listOfNotNull(it.text, it.desc, it.hint) }.joinToString(" ")
        return confirmTap(label, nodes) || hits.any { node -> resource(node)?.let { confirmTap(it, nodes) } == true }
    }

    fun preview(app: String?, lines: List<String>, allowed: (String) -> Boolean): String? {
        fun hidden(text: String) = restrictedText(text, locked = true)
        if (app.isNullOrBlank() || !allowed(app) || hidden(app) || lines.isEmpty()) return null
        if (lines.any(::hidden) || hidden(lines.joinToString(" "))) return null
        return (listOf(app) + lines).joinToString(" · ") { it.replace('\n', ' ').take(160) }
    }
}
