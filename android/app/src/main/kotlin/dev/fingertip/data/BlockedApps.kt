package dev.fingertip.data

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** All authorized sessions share these phone-side grants. */
data class BlockChoices(val blocked: Set<String> = emptySet(), val allowed: Set<String> = emptySet(), val lockNotifications: Boolean = false) {
    fun with(packageName: String, blocked: Boolean): BlockChoices =
        if (blocked) copy(blocked = this.blocked + packageName, allowed = allowed - packageName)
        else copy(blocked = this.blocked - packageName, allowed = allowed + packageName)
}

object BlockRules {
    /**
     * Android has no app category for finance, so the default is a short list of well-known payment
     * apps and banks whose names do not say "bank", plus every app whose name or label says it.
     */
    private val PAYMENT_PACKAGES = setOf(
        "com.eg.android.AlipayGphone",
        "com.tencent.mm", // WeChat Pay lives inside WeChat.
        "com.unionpay",
        "com.google.android.apps.walletnfcrel",
        "com.google.android.apps.nbu.paisa.user",
        "com.samsung.android.spay",
        "com.paypal.android.p2pmobile",
        "com.venmo",
        "com.squareup.cash",
        "com.zellepay.zelle",
        "com.revolut.revolut",
        "com.transferwise.android",
        "com.phonepe.app",
        "net.one97.paytm",
        "cmb.pb",
        "com.icbc",
        "com.chinamworld.main",
        "com.chase.sig.android",
        "com.wf.wellsfargomobile",
        "com.infonow.bofa",
        "com.citi.citimobile",
        "com.usaa.mobile.android.usaa",
        "com.americanexpress.android.acctsvcs.us",
    )
    private val BANK_WORDS = listOf("bank", "银行")

    fun protected(packageName: String, label: String): Boolean =
        packageName in setOf("dev.fingertip", "dev.fingertip.localtest", "com.android.systemui", "com.android.settings",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller") ||
            packageName.isBlank() ||
            packageName in PAYMENT_PACKAGES ||
            BANK_WORDS.any { packageName.contains(it, ignoreCase = true) || label.contains(it, ignoreCase = true) }

    fun isBlocked(packageName: String, label: String, choices: BlockChoices): Boolean =
        packageName !in choices.allowed || packageName in choices.blocked || protected(packageName, label)

    /**
     * The blocked package that keeps [command] out, or null. Keys stay allowed so the agent can leave, and
     * the app list shows no screen content. A launch is judged by the app it opens: opening an allowed app
     * leaves a blocked one, as home does.
     */
    fun blockedBy(command: String, launchTarget: String?, onScreen: () -> List<String>, isBlocked: (String) -> Boolean): String? =
        when (command) {
            "key", "list_apps" -> null
            "launch" -> launchTarget?.takeIf(isBlocked)
            else -> onScreen().firstOrNull(isBlocked)
        }
}

/** The apps an agent may never see or use. Process-wide, like [AgentState]. */
object BlockedApps {
    private const val PREFS = "blocked_apps"
    private const val KEY_BLOCKED = "blocked"
    // An override of the old blacklist was not consent to share under this policy.
    private const val KEY_ALLOWED = "grants_v2"
    private const val KEY_NOTIFICATIONS = "lock_notifications"

    private lateinit var prefs: SharedPreferences
    private lateinit var packageManager: PackageManager
    private val labels = ConcurrentHashMap<String, String>()

    private val _choices = MutableStateFlow(BlockChoices())
    val choices: StateFlow<BlockChoices> = _choices.asStateFlow()

    fun init(context: Context) {
        packageManager = context.packageManager
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _choices.value = BlockChoices(
            blocked = prefs.getStringSet(KEY_BLOCKED, emptySet())!!.toSet(),
            allowed = prefs.getStringSet(KEY_ALLOWED, emptySet())!!.toSet(),
            lockNotifications = prefs.getBoolean(KEY_NOTIFICATIONS, false),
        )
    }

    fun isBlocked(packageName: String): Boolean = BlockRules.isBlocked(packageName, label(packageName), choices.value)

    fun label(packageName: String): String = labels.getOrPut(packageName) {
        try {
            packageManager.getApplicationInfo(packageName, 0).loadLabel(packageManager).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            packageName // Hidden from this app by package visibility: the package name is the best name left.
        }
    }

    fun setBlocked(packageName: String, blocked: Boolean) {
        if (!blocked && BlockRules.protected(packageName, label(packageName))) return
        save(choices.value.with(packageName, blocked))
    }

    fun setLockNotifications(enabled: Boolean) = save(choices.value.copy(lockNotifications = enabled))

    fun revokeAll() = save(BlockChoices())

    private fun save(next: BlockChoices) {
        prefs.commitAsync {
            putStringSet(KEY_BLOCKED, next.blocked)
            putStringSet(KEY_ALLOWED, next.allowed)
            putBoolean(KEY_NOTIFICATIONS, next.lockNotifications)
            remove("allowed")
        }
        _choices.value = next
    }
}
