package dev.fingertip.service

import android.app.AlertDialog
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.os.Looper
import android.app.KeyguardManager
import android.text.InputType
import android.view.RoundedCorner
import android.view.WindowInsets
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import dev.fingertip.AgentService
import dev.fingertip.R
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
import org.robolectric.shadows.ShadowChoreographer
import dev.fingertip.data.ErrorCode
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun screenshotMasksEveryFieldAndRejectsUnknownBounds() {
        val image = Bitmap.createBitmap(12, 8, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.WHITE)
        val window = Rect(5, 10, 17, 18)
        val fields = listOf(Bounds(5, 10, 9, 13), Bounds(7, 16, 17, 18))
        ScreenPrivacy.maskFields(image, window, fields)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            val expected = if ((x < 4 && y < 3) || (x >= 2 && y >= 6)) Color.BLACK else Color.WHITE
            assertEquals(expected, image.getPixel(x, y))
        }
        for (invalid in listOf(Bounds(5, 10, 5, 10), Bounds(6, 11, 18, 18))) {
            val error = assertThrows(CommandException::class.java) {
                ScreenPrivacy.maskFields(image, window, listOf(invalid))
            }
            assertEquals(ErrorCode.SENSITIVE, error.code)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "xxhdpi")
    @Test
    fun glowStaysInsideTheRoundedScreen() {
        val service = Robolectric.buildService(AgentService::class.java).create().get()
        val view = EdgeGlowView(service)
        val bitmap = Bitmap.createBitmap(480, 960, Bitmap.Config.ARGB_8888)
        view.layout(0, 0, bitmap.width, bitmap.height)
        val corner = RoundedCorner(RoundedCorner.POSITION_TOP_LEFT, 156, 156, 156)
        view.onApplyWindowInsets(WindowInsets.Builder().setRoundedCorner(corner.position, corner).build())
        view.draw(Canvas(bitmap))
        // The diagonal crosses the screen edge at 156 * (1 - 1 / sqrt(2)).
        assertTrue(Color.alpha(bitmap.getPixel(47, 47)) > 128)
        assertTrue(Color.alpha(bitmap.getPixel(44, 44)) < 128)
        assertTrue(Color.alpha(bitmap.getPixel(51, 51)) < 128)
        assertTrue(Color.alpha(bitmap.getPixel(240, 2)) > 128)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun tapAndSwipeOnlyMarkTheActiveGesture() {
        val service = Robolectric.buildService(AgentService::class.java).create().get()
        val view = EdgeGlowView(service)
        val bitmap = Bitmap.createBitmap(480, 960, Bitmap.Config.ARGB_8888)
        view.layout(0, 0, bitmap.width, bitmap.height)
        fun frame(ms: Int) {
            repeat(ms / 10) { shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MILLISECONDS) }
            bitmap.eraseColor(Color.TRANSPARENT)
            view.draw(Canvas(bitmap))
        }
        ShadowChoreographer.setPaused(true)
        view.tap(120, 300, 50)
        frame(100)
        assertTrue(Color.green(bitmap.getPixel(120, 300)) > 0)
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(300, 120))

        view.trace(Path().apply { moveTo(300f, 720f); lineTo(300f, 240f) }, 600)
        frame(300)
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(120, 300))
        assertTrue(Color.alpha(bitmap.getPixel(300, 520)) > Color.alpha(bitmap.getPixel(300, 700)))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(300, 240))
        frame(800)
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(300, 240))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(300, 300))
        assertTrue(Color.green(bitmap.getPixel(240, 0)) > 0)
    }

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
    fun onePreviewApprovesTwoScreenshotsButNotAnotherAction() = runTest {
        val service = Robolectric.buildService(AgentService::class.java).create().get()
        shadowOf(service.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        val review = PhoneApproval(service)
        val image = Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888)
        val control = AgentState.control
        control.begin("test:session") { Action(atMillis = 1, kind = ActionKind.Screenshot, description = "Screenshot") }
        try {
            val first = async(start = CoroutineStart.UNDISPATCHED) {
                control.authorizeScreenshots {
                    review.request("example.notes", service.getString(R.string.review_screenshot), image)
                }
            }
            val button = ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE)
            assertEquals(service.getString(R.string.review_allow_session), button.text.toString())
            button.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            first.await()
            control.authorizeScreenshots { error("A second screenshot requested approval") }
            assertFalse(review.showing.value)

            val other = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { review.request("example.notes", "Delete note") }
            }
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(dialog.isShowing)
            assertEquals(service.getString(R.string.review_allow), dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(ErrorCode.DECLINED, (other.await().exceptionOrNull() as CommandException).code)
        } finally {
            control.finish()
            control.disconnected()
            image.recycle()
        }
    }

    @Test
    fun eachActionApprovalIsSingleUseAndExpiresClosed() = runTest {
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
