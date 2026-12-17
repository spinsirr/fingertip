package dev.fingertip.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings

enum class ConnectionSetting { Tailscale, Accessibility, TailscaleBattery, FingertipBattery, Autostart, BackgroundWindows, Language }

internal const val XIAOMI_SECURITY = "com.miui.securitycenter"

internal fun appInfo(packageName: String) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

internal fun DeviceChecks.batteryPage(packageName: String): Intent {
    val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null))
    if (packageName != MainViewModel.TAILSCALE_PACKAGE && !ignoringBattery) return request
    // Xiaomi opens the app's battery page. Other phones can show a request for Fingertip only.
    return if (xiaomi) request.setPackage(XIAOMI_SECURITY) else appInfo(packageName)
}
