package dev.fingertip.service

import android.view.accessibility.AccessibilityNodeInfo
import dev.fingertip.data.ErrorCode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UiTreeTest {
    private val box = Bounds(0, 0, 100, 50)

    private val nodes = listOf(
        UiNode(0, null, 0, "FrameLayout", null, "Search bar", null, clickable = true, bounds = box),
        UiNode(1, 0, 1, "EditText", null, null, "Search apps", editable = true, focused = true, bounds = box),
        UiNode(2, null, 0, "RecyclerView", null, null, null, scrollable = true, bounds = Bounds(0, 50, 100, 900)),
        UiNode(3, 2, 1, "LinearLayout", null, null, null, clickable = true, bounds = box),
        UiNode(4, 3, 2, "TextView", "Wi-Fi \"home\"\nOn", null, null, bounds = box),
        UiNode(5, 2, 1, "Switch", "Bluetooth", null, null, clickable = true, checkable = true, bounds = box),
        UiNode(6, null, 0, "TextView", "Settings", null, null, bounds = box),
        UiNode(7, null, 0, "Button", "Settings", null, null, clickable = true, enabled = false, bounds = box),
    )

    @Test
    fun formatsHeaderAndIndentedLines() {
        val text = UiTree.format(ScreenHeader("com.android.settings", 1080, 2400, 0, false), nodes, withBounds = false)
        assertEquals(
            """
            screen: package=com.android.settings size=1080x2400 rotation=0 locked=no
            [0] FrameLayout desc="Search bar" (click)
              [1] EditText "" hint="Search apps" (edit, focused)
            [2] RecyclerView (scroll)
              [3] LinearLayout (click)
                [4] TextView "Wi-Fi \"home\"\nOn"
              [5] Switch "Bluetooth" (click, unchecked)
            [6] TextView "Settings"
            [7] Button "Settings" (click, disabled)
            """.trimIndent(),
            text,
        )
        val withBounds = UiTree.format(ScreenHeader(null, 1, 2, 90, true), nodes.take(1), withBounds = true)
        assertEquals(
            "screen: package=none size=1x2 rotation=90 locked=yes\n[0] FrameLayout desc=\"Search bar\" (click) bounds=[0,0,100,50]",
            withBounds,
        )
    }

    @Test
    fun matchResolvesToClickableAncestorAndPrefersExact() {
        val wifi = UiTree.match(nodes, "wi-fi", long = false)
        assertEquals(4, wifi.matched.id)
        assertEquals(3, wifi.actionNode?.id)

        assertEquals(5, UiTree.match(nodes, "  BLUETOOTH ", long = false).actionNode?.id)
        // "Search" matches only as a substring of the description: one target.
        assertEquals(0, UiTree.match(nodes, "search", long = false).actionNode?.id)
        // No long-clickable node in the chain: tap the matched node's center.
        assertNull(UiTree.match(nodes, "bluetooth", long = true).actionNode)
    }

    @Test
    fun matchFailsWhenAmbiguousOrMissing() {
        val ambiguous = assertThrows(CommandException::class.java) { UiTree.match(nodes, "settings", long = false) }
        assertTrue(ambiguous.message!!, ambiguous.message!!.contains("[6] TextView \"Settings\""))
        assertTrue(ambiguous.message!!, ambiguous.message!!.contains("[7] Button \"Settings\""))
        assertEquals(ErrorCode.AMBIGUOUS, ambiguous.code)
        val missing = assertThrows(CommandException::class.java) { UiTree.match(nodes, "printer", long = false) }
        assertEquals(ErrorCode.NO_MATCH, missing.code)
        val empty = assertThrows(CommandException::class.java) { UiTree.match(nodes, " ", long = false) }
        assertEquals(ErrorCode.BAD_ARGS, empty.code)
    }

    @Test
    fun scrollTargetIsTheNodeItsScrollableAncestorOrTheLargestList() {
        val small = UiNode(8, null, 0, "HorizontalScrollView", null, null, null, scrollable = true, bounds = box)
        val withSmall = nodes + small
        assertEquals(2, UiTree.scrollTarget(withSmall, null).id)
        assertEquals(2, UiTree.scrollTarget(withSmall, 4).id)
        assertEquals(8, UiTree.scrollTarget(withSmall, 8).id)
        assertEquals(
            ErrorCode.NOT_SCROLLABLE,
            assertThrows(CommandException::class.java) { UiTree.scrollTarget(withSmall, 6) }.code,
        )
        assertEquals(
            ErrorCode.STALE_NODE,
            assertThrows(CommandException::class.java) { UiTree.scrollTarget(withSmall, 99) }.code,
        )
        assertThrows(CommandException::class.java) { UiTree.scrollTarget(nodes.take(2), null) }
    }

    @Test
    fun scrollChoicePrefersDirectionalActionsAndSeesTheEnd() {
        val down = android.R.id.accessibilityActionScrollDown
        val up = android.R.id.accessibilityActionScrollUp
        val forward = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        val backward = AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        assertEquals(ScrollChoice.Action(down), UiTree.scrollChoice(setOf(down, forward), ScrollDirection.DOWN))
        // Directional actions present but not this one: the node cannot go this way.
        assertEquals(ScrollChoice.End, UiTree.scrollChoice(setOf(down, forward, backward), ScrollDirection.UP))
        assertEquals(ScrollChoice.Action(backward), UiTree.scrollChoice(setOf(forward, backward), ScrollDirection.UP))
        assertEquals(ScrollChoice.End, UiTree.scrollChoice(setOf(backward), ScrollDirection.DOWN))
        assertEquals(ScrollChoice.Swipe, UiTree.scrollChoice(setOf(AccessibilityNodeInfo.ACTION_CLICK), ScrollDirection.DOWN))
        assertEquals(ScrollChoice.End, UiTree.scrollChoice(setOf(up), ScrollDirection.DOWN))
    }

    @Test
    fun scrollSwipeMovesTheFingerAgainstTheDirection() {
        val list = Bounds(0, 100, 400, 900)
        assertEquals(SwipeLine(200, 700, 200, 300), UiTree.scrollSwipe(list, ScrollDirection.DOWN))
        assertEquals(SwipeLine(200, 300, 200, 700), UiTree.scrollSwipe(list, ScrollDirection.UP))
        assertEquals(SwipeLine(300, 500, 100, 500), UiTree.scrollSwipe(list, ScrollDirection.RIGHT))
    }
}
