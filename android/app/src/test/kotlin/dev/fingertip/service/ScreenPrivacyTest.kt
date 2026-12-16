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
    fun irreversibleOrAmbiguousTapsNeedApproval() {
        for (label in listOf("Send", "Delete draft", "Submit", "发送", "删除", "提交", "确定", "", " ")) {
            assertTrue(label, ScreenPrivacy.confirmTap(label, long = false, gesture = false))
        }
        assertTrue(ScreenPrivacy.confirmTap("Open", long = true, gesture = false))
        assertTrue(ScreenPrivacy.confirmTap("Open", long = false, gesture = true))
        assertFalse(ScreenPrivacy.confirmTap("Open", long = false, gesture = false))
    }
}
