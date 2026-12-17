package dev.fingertip.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import dev.fingertip.data.BlockedApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class BlockedAppsViewModelTest {
    @Test
    fun changingTheSwitchMovesTheAppWithoutReloadingTheList() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pkg = "com.android.settings"
        val launcher = ComponentName(pkg, "com.android.settings.Settings")
        val pm = shadowOf(app.packageManager)
        pm.addActivityIfNotPresent(launcher)
        pm.addIntentFilterForActivity(launcher, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        })
        BlockedApps.init(app)
        Dispatchers.setMain(Dispatchers.Default)
        val model = BlockedAppsViewModel(app)
        try {
            model.reload()
            suspend fun section(blocked: Boolean): BlockedAppRow {
                val state = withTimeout(5_000) {
                    model.uiState.first { state ->
                        (state.blocked + state.others).any { it.packageName == pkg && it.blocked == blocked }
                    }
                }
                val rows = if (blocked) state.blocked else state.others
                assertEquals(1, rows.count { it.packageName == pkg })
                return rows.single { it.packageName == pkg }
            }
            val allowed = section(false)
            assertFalse(allowed.protected)
            val icon = allowed.icon
            model.setBlocked(pkg, true)
            assertSame(icon, section(true).icon)
            model.setBlocked(pkg, false)
            assertSame(icon, section(false).icon)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}
