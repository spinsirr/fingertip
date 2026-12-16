package dev.fingertip.service

import android.app.AlertDialog
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.app.KeyguardManager
import android.text.InputType
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import dev.fingertip.AgentService
import dev.fingertip.data.Action
import dev.fingertip.data.ActionKind
import dev.fingertip.data.AgentState
import dev.fingertip.data.BlockedApps
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.robolectric.shadows.ShadowAlertDialog
import dev.fingertip.data.ErrorCode
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PhonePrivacyTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun glowFollowsControlAndNeverTakesFocusOrTouch() = runTest {
        val service = Robolectric.buildService(AgentService::class.java).create().get()
        val review = MutableStateFlow(false)
        val watcher = launch { EdgeGlow(service).watch(review) }
        fun edges() = WindowInspector.getGlobalWindowViews().filterIsInstance<EdgeGlowView>()
        runCurrent()
        assertTrue(edges().isEmpty())
        AgentState.control.begin("test") { Action(atMillis = 1, kind = ActionKind.Tap, description = "Tap") }
        try {
            runCurrent()
            val view = edges().single()
            fun edgeColor(): Int {
                val image = Bitmap.createBitmap(360, 720, Bitmap.Config.ARGB_8888)
                view.layout(0, 0, image.width, image.height)
                view.draw(Canvas(image))
                assertEquals(Color.TRANSPARENT, image.getPixel(image.width / 2, image.height / 2))
                return image.getPixel(image.width - 1, image.height / 2)
            }
            val params = view.layoutParams as LayoutParams
            assertTrue(params.flags and LayoutParams.FLAG_NOT_TOUCHABLE != 0)
            assertTrue(params.flags and LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            assertFalse(view.awaitingApproval)
            val green = edgeColor()
            assertTrue(Color.green(green) > Color.red(green))
            review.value = true
            runCurrent()
            assertTrue(edges().single().awaitingApproval)
            val amber = edgeColor()
            assertTrue(Color.red(amber) > Color.green(amber))
            AgentState.control.setPaused(true)
            runCurrent()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            assertTrue(edges().isEmpty())
        } finally {
            watcher.cancelAndJoin()
            AgentState.control.finish()
            AgentState.control.disconnected()
            AgentState.control.setPaused(false)
        }
    }

    @Test
    fun passwordFlagsAndHintsIndependentlyBlockAField() {
        val field = AccessibilityNodeInfo()
        field.isPassword = true
        assertTrue(ScreenPrivacy.restricted(field))
        field.isPassword = false
        field.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        assertTrue(ScreenPrivacy.restricted(field))
        field.inputType = InputType.TYPE_CLASS_TEXT
        field.hintText = "One-time code"
        assertTrue(ScreenPrivacy.restricted(field))
        field.hintText = "Notes"
        assertFalse(ScreenPrivacy.restricted(field))
    }

    @Test
    fun runnerDoesNotExposeScreenOrAcceptKeysWhenLocked() = runBlocking {
        val service = Robolectric.buildService(AgentService::class.java).create().get()
        BlockedApps.init(service)
        shadowOf(service.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        val runner = CommandRunner(service)
        val summary = runner.run("ui_tree", JSONObject()).getString("tree")
        assertTrue(summary.contains("locked=yes"))
        assertTrue(summary.contains("time="))
        assertTrue(summary.contains("package=none"))
        assertFalse(summary.contains("notification:"))
        assertFalse(summary.contains("[0]"))
        for (command in listOf("key", "screenshot", "launch", "type", "tap", "swipe", "scroll", "list_apps")) {
            val error = runCatching { runner.run(command, JSONObject().put("key", "home")) }.exceptionOrNull()
            assertEquals(command, ErrorCode.LOCKED, (error as CommandException).code)
        }
    }

    @Test
    fun eachApprovalIsSingleUseAndExpiresClosed() = runTest {
        val service = Robolectric.buildService(AgentService::class.java).create().get()
        shadowOf(service.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        val review = PhoneApproval(service)
        AgentState.control.begin("test") { Action(atMillis = 1, kind = ActionKind.Tap, description = "Tap") }
        try {
            fun ask() = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { review.request("example.notes", "Delete note") }
            }
            val first = ask()
            assertTrue(review.showing.value)
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            first.await().getOrThrow()
            assertFalse(review.showing.value)
            assertFalse(dialog.isShowing)

            val denied = ask()
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(ErrorCode.DECLINED, (denied.await().exceptionOrNull() as CommandException).code)
            assertFalse(review.showing.value)

            val expired = ask()
            assertEquals(ErrorCode.DECLINED, (expired.await().exceptionOrNull() as CommandException).code)
            assertFalse(review.showing.value)
            assertFalse(ShadowAlertDialog.getLatestAlertDialog().isShowing)
        } finally {
            AgentState.control.finish()
            AgentState.control.disconnected()
        }
    }

    @Test
    fun descriptionsNeverContainCommandTextOrQueries() {
        val service = Robolectric.buildService(AgentService::class.java).create().get()
        val runner = CommandRunner(service)
        val args = JSONObject().put("text", "private").put("untilText", "private")
        for (command in listOf("type", "tap", "scroll")) assertFalse(runner.describe(command, args).contains("private"))
    }
}
