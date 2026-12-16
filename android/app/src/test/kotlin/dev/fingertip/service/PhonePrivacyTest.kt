package dev.fingertip.service

import android.app.AlertDialog
import android.app.Application
import android.os.Looper
import android.app.KeyguardManager
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import dev.fingertip.AgentService
import dev.fingertip.data.Action
import dev.fingertip.data.ActionKind
import dev.fingertip.data.AgentState
import dev.fingertip.data.BlockedApps
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PhonePrivacyTest {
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
        AgentState.control.begin("test", "test") { Action(atMillis = 1, kind = ActionKind.Tap, description = "Tap") }
        try {
            fun ask() = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { review.request("example.notes", "Delete note") }
            }
            val first = ask()
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            first.await().getOrThrow()
            assertFalse(dialog.isShowing)

            val denied = ask()
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(ErrorCode.DECLINED, (denied.await().exceptionOrNull() as CommandException).code)

            val expired = ask()
            assertEquals(ErrorCode.DECLINED, (expired.await().exceptionOrNull() as CommandException).code)
            assertFalse(ShadowAlertDialog.getLatestAlertDialog().isShowing)
        } finally {
            AgentState.control.finish()
            AgentState.control.disconnected("test")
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
