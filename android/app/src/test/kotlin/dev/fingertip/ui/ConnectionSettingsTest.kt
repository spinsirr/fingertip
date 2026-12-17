package dev.fingertip.ui

import android.app.Application
import android.content.res.Configuration
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import dev.fingertip.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ConnectionSettingsTest {
    @Test fun guideAndPairingUseTheSameLanguage() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        fun labels(locale: Locale): List<String> {
            val config = Configuration(app.resources.configuration).apply { setLocale(locale) }
            val context = app.createConfigurationContext(config)
            return listOf(R.string.keep_connected, R.string.paired_start, R.string.app_language).map { context.getString(it) }
        }
        val english = listOf("Keep connected", "Start paired access", "Language")
        assertEquals(english, labels(Locale.ENGLISH))
        assertEquals(listOf("保持连接", "开启配对访问", "应用语言"), labels(Locale.SIMPLIFIED_CHINESE))
        assertEquals(english, labels(Locale.JAPANESE))
    }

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
