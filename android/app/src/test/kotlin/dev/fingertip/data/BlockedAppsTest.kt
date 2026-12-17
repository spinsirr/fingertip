package dev.fingertip.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BlockedAppsTest {
    @Test
    fun upgradingKeepsExplicitBlocksAndAllowsNewApps() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("blocked_apps", Context.MODE_PRIVATE)
        prefs.edit().putStringSet("blocked", setOf("example.private", "dev.fingertip"))
            .putStringSet("grants_v2", setOf("example.notes")).apply()
        BlockedApps.init(context)
        assertTrue(BlockedApps.isBlocked("example.private"))
        assertFalse(BlockedApps.isBlocked("example.notes"))
        assertFalse(BlockedApps.isBlocked("example.new"))
        assertTrue(BlockedApps.isBlocked("dev.fingertip"))
        assertFalse(BlockedApps.isBlocked("com.android.settings"))
        assertFalse(BlockedApps.choices.value.lockNotifications)
    }

    @Test
    fun rulesTakeEffectBeforeDiskWritesAndReloadInOrder() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("blocked_apps", Context.MODE_PRIVATE)
        val app = "example.notes"
        BlockedApps.init(context)
        val release = CountDownLatch(1)
        prefs.commitAsync { check(release.await(5, TimeUnit.SECONDS)) }
        try {
            BlockedApps.setBlocked(app, true)
            assertTrue(BlockedApps.isBlocked(app))
            BlockedApps.setBlocked(app, false)
            assertFalse(BlockedApps.isBlocked(app))
            BlockedApps.setBlocked(app, true)
            assertTrue(prefs.all.isEmpty())
        } finally {
            release.countDown()
        }
        prefs.commitAsync {}.join()
        BlockedApps.init(context)
        assertTrue(BlockedApps.isBlocked(app))
        assertFalse(BlockedApps.choices.value.lockNotifications)
        BlockedApps.setLockNotifications(true)
        BlockedApps.setBlocked(app, false)
        prefs.commitAsync {}.join()
        BlockedApps.init(context)
        assertTrue(BlockedApps.choices.value.lockNotifications)
        assertFalse(BlockedApps.isBlocked(app))
        BlockedApps.revokeAll()
        prefs.commitAsync {}.join()
        BlockedApps.init(context)
        assertTrue(BlockedApps.isBlocked(app))
        assertFalse(BlockedApps.choices.value.lockNotifications)
        BlockedApps.setBlocked(app, false)
        assertFalse(BlockedApps.isBlocked(app))
        assertTrue(BlockedApps.isBlocked("example.other"))
        prefs.commitAsync {}.join()
    }
}
