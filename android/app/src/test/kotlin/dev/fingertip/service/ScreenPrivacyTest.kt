package dev.fingertip.service

import dev.fingertip.data.ErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPrivacyTest {
    @Test
    fun lockedPhoneHasExactlyOneReadPath() {
        LockScreen.requireRead("ui_tree")
        for (command in listOf("tap", "swipe", "scroll", "type", "key", "launch", "list_apps", "screenshot", "future")) {
            val error = assertThrows(CommandException::class.java) { LockScreen.requireRead(command) }
            assertEquals(command, ErrorCode.LOCKED, error.code)
        }
    }

    @Test
    fun credentialsAndPaymentsAreStoppedBeforeAnyApproval() {
        for (value in listOf("Verify password", "Enter PIN", "API key", "验证码", "校验码", "OＴＰ",
            "pay now", "确认支付", "checkout", "card number", "身份证", "１２３４", "1 2-3 4", "12\u200B34")) {
            assertTrue(value, ScreenPrivacy.restricted(value))
        }
        for (value in listOf("Weather", "9:30", "Notes", "明天见", "Open file")) {
            assertFalse(value, ScreenPrivacy.restricted(value))
        }
    }

    @Test
    fun previewsRequireKnownAllowedSourceAndAllFieldsSafe() {
        fun preview(app: String?, vararg parts: String) = ScreenPrivacy.preview(app, parts.toList()) { it == "Notes" }
        assertNull(preview(null, "Example"))
        assertNull(preview("Messages", "Example"))
        assertNull(preview("Notes", "Example", "verification code"))
        assertNull(preview("Notes", "12", "34"))
        assertEquals("Notes · Reminder · Lunch", preview("Notes", "Reminder", "Lunch"))
    }

    @Test
    fun directGesturesNeedAnUnambiguousOrdinaryTarget() {
        val area = Bounds(0, 0, 320, 640)
        val tab = UiNode(0, null, 0, "Button", "Next", null, null, clickable = true, bounds = area)
        val delete = tab.copy(id = 1, text = "删除")
        assertEquals(tab, ScreenPrivacy.directTap(listOf(tab), 50, 60))
        assertNull(ScreenPrivacy.directTap(listOf(tab), 320, 60))
        assertNull(ScreenPrivacy.directTap(listOf(tab, delete), 50, 60))
        assertNull(ScreenPrivacy.directTap(listOf(delete), 50, 60))
        assertNull(ScreenPrivacy.directTap(listOf(tab.copy(text = null)), 50, 60))
        assertNull(ScreenPrivacy.directTap(listOf(tab.copy(checkable = true)), 50, 60))
        val list = tab.copy(clickable = false, scrollable = true)
        assertTrue(ScreenPrivacy.directSwipe(listOf(list), 50, 500, 50, 140, 16))
        assertFalse(ScreenPrivacy.directSwipe(listOf(list), 50, 500, 51, 499, 16))
        assertFalse(ScreenPrivacy.directSwipe(listOf(list), 50, 500, 50, 650, 16))
        assertFalse(ScreenPrivacy.directSwipe(listOf(list, delete), 50, 500, 50, 140, 16))
    }

    @Test
    fun irreversibleOrAmbiguousTapsNeedApproval() {
        for (label in listOf("Send", "Delete draft", "Submit", "发送", "删除", "提交", "确定", "", " ")) {
            assertTrue(label, ScreenPrivacy.confirmTap(label, long = false, gesture = false))
        }
        assertTrue(ScreenPrivacy.confirmTap("Open", long = true, gesture = false))
        assertTrue(ScreenPrivacy.confirmTap("Open", long = false, gesture = true))
        assertFalse(ScreenPrivacy.confirmTap("Open", long = false, gesture = false))
    }
}
