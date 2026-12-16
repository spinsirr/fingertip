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
        assertTrue(BlockedApps.isBlocked(app))
        assertFalse(BlockedApps.choices.value.lockNotifications)
    }
}
