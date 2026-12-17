package dev.fingertip.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.BatteryManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.fingertip.data.BlockedApps
import dev.fingertip.data.BlockRules
import dev.fingertip.data.ErrorCode
import org.json.JSONObject
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** No actionable nodes, application roots, notification listener or hidden notification extras. */
internal class LockScreen(private val service: AccessibilityService) {
    fun read(command: String, header: ScreenHeader): JSONObject {
        requireRead(command)
        val battery = service.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val text = buildString {
            append(UiTree.format(header.copy(packageName = null, locked = true), emptyList(), false))
            append("\ntime=").append(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))
            if (battery in 0..100) append(" battery=").append(battery).append('%')
            if (BlockedApps.choices.value.lockNotifications) {
                for (line in previews()) append("\nnotification: ").append(line)
            }
        }
        if (!service.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) {
            throw CommandException(ErrorCode.STALE_NODE, "The lock screen changed.")
        }
        return JSONObject().put("tree", text)
    }

    private fun previews(): List<String> {
        val pm = service.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.distinct().groupBy(BlockedApps::label)
        val result = linkedSetOf<String>()
        fun visit(node: AccessibilityNodeInfo, row: MutableList<AccessibilityNodeInfo>?) {
            if (!node.isVisibleToUser || result.size >= 10) return
            val id = node.viewIdResourceName
            if (id == "com.android.systemui:id/expandableNotificationRow" ||
                id == "com.android.systemui:id/notification_content" || id == "android:id/status_bar_latest_event_content") {
                val fields = mutableListOf<AccessibilityNodeInfo>()
                for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it, fields) }
                if (fields.any(ScreenPrivacy::restricted)) return
                val app = fields.filter { it.viewIdResourceName == "android:id/app_name_text" }
                    .mapNotNull { it.text?.toString() }.distinct().singleOrNull()
                val lines = fields.filter { it.viewIdResourceName in TEXT_IDS }.mapNotNull { it.text?.toString() }
                ScreenPrivacy.preview(app, lines) { name ->
                    apps[name]?.singleOrNull()?.let { !BlockRules.requiresOwnerReview(it) && !BlockedApps.isBlocked(it) } == true
                }?.let(result::add)
                return
            }
            if (row != null) row.add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it, row) }
        }
        for (window in service.windows) {
            if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
            val root = window.root ?: continue
            if (root.packageName?.toString() == "com.android.systemui") visit(root, null)
        }
        return result.toList()
    }

    companion object {
        private val TEXT_IDS = setOf("android:id/title", "android:id/text", "android:id/big_text")

        fun requireRead(command: String) {
            if (command != "ui_tree") throw CommandException(ErrorCode.LOCKED, "Only a text summary is available while locked.")
        }
    }
}
