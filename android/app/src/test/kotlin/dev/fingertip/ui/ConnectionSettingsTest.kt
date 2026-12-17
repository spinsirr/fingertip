package dev.fingertip.ui

import android.app.Application
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ConnectionSettingsTest {
    @Test fun batteryPagesKeepTheAppsSeparate() {
        val fingertip = ApplicationProvider.getApplicationContext<Application>().packageName
        val tailscale = MainViewModel.TAILSCALE_PACKAGE
        val device = DeviceChecks(ignoringBattery = false, tailscale = Tailscale.On)

        val request = device.batteryPage(fingertip)
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, request.action)
        assertEquals(fingertip, request.data?.schemeSpecificPart)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, device.copy(ignoringBattery = true).batteryPage(fingertip).action)

        val details = device.batteryPage(tailscale)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, details.action)
        assertEquals(tailscale, details.data?.schemeSpecificPart)
        val xiaomi = device.copy(xiaomi = true).batteryPage(tailscale)
        assertEquals("com.miui.securitycenter", xiaomi.`package`)
        assertEquals(tailscale, xiaomi.data?.schemeSpecificPart)
    }
}
