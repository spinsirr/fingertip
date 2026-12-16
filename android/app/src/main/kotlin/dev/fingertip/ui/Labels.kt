package dev.fingertip.ui

import android.content.Context
import android.content.pm.PackageManager
import dev.fingertip.R
import java.util.concurrent.ConcurrentHashMap

/** The names the user sees for agents and apps, the same on the app screen and in the notification. */
class Labels(private val context: Context) {
    private val apps = ConcurrentHashMap<String, String>()

    fun agent(client: String?): String =
        ActivityGrouping.agentName(client) ?: context.getString(R.string.activity_agent_unknown)

    fun app(packageName: String?): String {
        if (packageName == null) return context.getString(R.string.activity_app_unknown)
        return apps.getOrPut(packageName) {
            try {
                context.packageManager.getApplicationInfo(packageName, 0).loadLabel(context.packageManager).toString()
            } catch (_: PackageManager.NameNotFoundException) {
                packageName // Removed, or hidden from this app by package visibility: the package name is the best name left.
            }
        }
    }
}
