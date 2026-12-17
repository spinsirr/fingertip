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
    fun ordinaryLabelsDoNotHideAnUnlockedScreen() {
        for (label in listOf("支付宝", "Alipay", "2026 年", "2026-12-17", "12/17/2026",
            "San Jose, CA 95112", "ZIP code 95112", "GeForce RTX 4090")) {
            assertFalse(label, ScreenPrivacy.restricted(label))
        }
        for (value in listOf("支付宝付款", "确认支付", "2026 年 验证码 1234", "Your code is 1234",
            "Code: 123-456", "Card 4111 1111 1111 1111", "123456", "2026")) {
            assertTrue(value, ScreenPrivacy.restricted(value))
        }
        assertNull(ScreenPrivacy.preview("Notes", listOf("RTX 4090")) { true })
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
    fun approvalDependsOnTheActionInsteadOfTheGesture() {
        val bounds = Bounds(0, 0, 320, 80)
        val next = UiNode(0, null, 0, "Button", "确认按钮", null, null, clickable = true, bounds = bounds)
        val page = listOf(next, next.copy(id = 1, text = "Search", bounds = Bounds(0, 90, 320, 170)))
        for (label in listOf("确认按钮", "OK", "Continue", "完成", "Next", "confirm_button", "Postcode", "Save")) {
            assertFalse(label, ScreenPrivacy.confirmTap(label, page))
        }
        assertFalse(ScreenPrivacy.confirmAt(page, 50, 60))
        assertFalse(ScreenPrivacy.confirmAt(page, 50, 210))
        assertTrue(ScreenPrivacy.confirmAt(page, 50, 60) { "btnSend" })
        assertFalse(ScreenPrivacy.confirmAt(page, 50, 60) { "btnConfirm" })
        val warning = next.copy(id = 1, text = "删除文件？", clickable = false, bounds = Bounds(0, 90, 320, 160))
        assertTrue(ScreenPrivacy.confirmTap("确认", listOf(next, warning)))
        assertTrue(ScreenPrivacy.confirmAt(listOf(next, warning), 50, 60))
        for (label in listOf("Send", "Delete draft", "Submit", "btn_send", "发送", "删除", "提交", "允许", "授权")) {
            assertTrue(label, ScreenPrivacy.confirmTap(label, page))
            assertTrue(label, ScreenPrivacy.confirmAt(listOf(next.copy(text = label)), 50, 60))
        }
    }
}
