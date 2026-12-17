package dev.fingertip.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockRulesTest {
    private val alipay = "com.eg.android.AlipayGphone"
    private val launcher = "com.miui.home"
    private val edge = "com.microsoft.emmx"
    private val blocked = setOf(alipay)
    private fun isBlocked(packageName: String) = packageName in blocked

    @Test
    fun aBlockedAppOnScreenKeepsOutReadsAndActions() {
        for (command in listOf("ui_tree", "screenshot", "tap", "swipe", "scroll", "type")) {
            assertEquals(command, alipay, BlockRules.blockedBy(command, null, { listOf("com.android.systemui", alipay) }, ::isBlocked))
        }
    }

    @Test
    fun allowedAppsOnScreenKeepNothingOut() {
        assertNull(BlockRules.blockedBy("tap", null, { listOf("com.android.systemui", edge) }, ::isBlocked))
    }

    @Test
    fun keysAndTheAppListDoNotReadWindows() {
        for (command in listOf("key", "list_apps")) {
            assertNull(BlockRules.blockedBy(command, null, { error("Unexpected window read") }, ::isBlocked))
        }
    }

    @Test
    fun aLaunchIsJudgedByTheAppItOpens() {
        assertEquals(alipay, BlockRules.blockedBy("launch", alipay, { listOf(launcher) }, ::isBlocked))
        assertNull(BlockRules.blockedBy("launch", edge, { listOf(alipay) }, ::isBlocked))
    }

    @Test
    fun ordinaryAppsHaveAccessByDefaultAndProtectedAppsStayBlocked() {
        val none = BlockChoices()
        assertTrue(BlockRules.isBlocked(alipay, "支付宝", none))
        assertTrue(BlockRules.isBlocked("com.tencent.mm", "微信", none))
        assertTrue(BlockRules.isBlocked("com.example.mobile", "中国银行", none))
        assertTrue(BlockRules.isBlocked("com.bankcomm.Bankcomm", "交通银行", none))
        assertTrue(BlockRules.isBlocked("com.example.app", "Ally Bank", none))
        assertFalse(BlockRules.isBlocked(edge, "Edge", none))
        assertFalse(BlockRules.isBlocked("com.xingin.xhs", "小红书", none))
    }

    @Test
    fun ownerReviewAppsAllowOrdinaryAccessUnlessBlocked() {
        for (pkg in listOf("dev.fingertip", "com.android.settings")) {
            assertTrue(BlockRules.requiresOwnerReview(pkg))
            assertFalse(BlockRules.isBlocked(pkg, pkg, BlockChoices()))
            assertTrue(BlockRules.isBlocked(pkg, pkg, BlockChoices().with(pkg, true)))
            assertTrue(BlockRules.isBlocked(pkg, pkg, BlockChoices(grantsAfterRevocation = emptySet())))
        }
        assertFalse(BlockRules.requiresOwnerReview(edge))
    }

    @Test
    fun explicitBlocksAndProtectedAppsOverrideAccess() {
        val choices = BlockChoices().with(alipay, blocked = false).with(edge, blocked = true)
        assertTrue(BlockRules.isBlocked(alipay, "支付宝", choices))
        assertTrue(BlockRules.isBlocked(edge, "Edge", choices))
        assertFalse(BlockRules.isBlocked(edge, "Edge", choices.with(edge, false)))
        for (pkg in listOf("dev.fingertip.localtest", "com.android.systemui",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller")) {
            assertTrue(BlockRules.isBlocked(pkg, pkg, choices.with(pkg, false)))
        }
        val changedBack = choices.with(alipay, blocked = true)
        assertTrue(BlockRules.isBlocked(alipay, "支付宝", changedBack))
    }
}
