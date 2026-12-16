package dev.fingertip.service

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
            """(?<!\p{Nd})(?:\p{Nd}[ .-]?){4,}(?!\p{Nd})|(?:sk-|ghp_|AKIA)[a-z0-9_-]{12,}""",
        RegexOption.IGNORE_CASE,
    )
    private val formatChars = Regex("""\p{Cf}""")
    private val risky = Regex(
        """\b(ok|yes|accept|agree|allow|done|continue|apply|save)\b|send|delete|remove|submit|confirm|erase|discard|post|publish|share|upload|trash|clear|sign out|uninstall|""" +
            """完成|保存|继续|允许|发送|发出|删除|移除|提交|确认|确定|清空|发布|分享|转发|上传|卸载|注销|丢弃|清除|同意|授权""",
        RegexOption.IGNORE_CASE,
    )

    fun restricted(value: CharSequence?): Boolean {
        if (value.isNullOrBlank()) return false
        if (value.length > 4096) return true
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).replace(formatChars, "")
        return secret.containsMatchIn(normalized)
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

    fun confirmTap(label: String, long: Boolean, gesture: Boolean): Boolean =
        long || gesture || label.isBlank() || risky.containsMatchIn(label)

    fun preview(app: String?, lines: List<String>, allowed: (String) -> Boolean): String? {
        if (app.isNullOrBlank() || !allowed(app) || restricted(app) || lines.isEmpty()) return null
        if (lines.any(::restricted) || restricted(lines.joinToString(" "))) return null
        return (listOf(app) + lines).joinToString(" · ") { it.replace('\n', ' ').take(160) }
    }
}
