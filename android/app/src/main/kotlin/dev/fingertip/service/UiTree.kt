package dev.fingertip.service

import android.view.accessibility.AccessibilityNodeInfo
import dev.fingertip.data.ErrorCode

data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val area: Long get() = maxOf(0, right - left).toLong() * maxOf(0, bottom - top)
}

/** [DOWN] shows what is below, like scrolling a page down. */
enum class ScrollDirection { UP, DOWN, LEFT, RIGHT }

sealed interface ScrollChoice {
    data class Action(val id: Int) : ScrollChoice
    /** The node offers no scroll action at all. */
    data object Swipe : ScrollChoice
    /** The node scrolls, but not in this direction any more. */
    data object End : ScrollChoice
}

data class SwipeLine(val x1: Int, val y1: Int, val x2: Int, val y2: Int)

/** One listed node. [parent] is the id of the nearest listed ancestor; [depth] counts listed ancestors. */
data class UiNode(
    val id: Int,
    val parent: Int?,
    val depth: Int,
    val cls: String,
    val text: String?,
    val desc: String?,
    val hint: String?,
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val focused: Boolean = false,
    val enabled: Boolean = true,
    val bounds: Bounds,
)

data class ScreenHeader(val packageName: String?, val width: Int, val height: Int, val rotation: Int, val locked: Boolean)

object UiTree {
    private const val MAX_TEXT = 200

    fun format(header: ScreenHeader, nodes: List<UiNode>, withBounds: Boolean): String = buildString {
        append("screen: package=").append(header.packageName ?: "none")
            .append(" size=").append(header.width).append('x').append(header.height)
            .append(" rotation=").append(header.rotation)
            .append(" locked=").append(if (header.locked) "yes" else "no")
        for (node in nodes) {
            append('\n')
            repeat(node.depth) { append("  ") }
            append(line(node, withBounds))
        }
    }

    /** The tree while a blocked app is on screen: the header line and a line that says why there is no more. */
    fun withheld(header: ScreenHeader): String =
        format(header, emptyList(), false) +
            "\nblocked: Screen hidden. Ask the user to do this step on the phone."

    fun line(node: UiNode, withBounds: Boolean = false, withId: Boolean = true): String = buildString {
        if (withId) append('[').append(node.id).append("] ")
        append(node.cls)
        if (!node.text.isNullOrEmpty() || node.editable) append(' ').append(quote(node.text.orEmpty()))
        if (!node.desc.isNullOrEmpty() && node.desc != node.text) append(" desc=").append(quote(node.desc))
        if (!node.hint.isNullOrEmpty()) append(" hint=").append(quote(node.hint))
        val flags = buildList {
            if (node.clickable) add("click")
            if (node.longClickable) add("long-click")
            if (node.editable) add("edit")
            if (node.scrollable) add("scroll")
            if (node.checkable) add(if (node.checked) "checked" else "unchecked")
            if (node.focused) add("focused")
            if (!node.enabled) add("disabled")
        }
        if (flags.isNotEmpty()) append(" (").append(flags.joinToString(", ")).append(')')
        if (withBounds) {
            val b = node.bounds
            append(" bounds=[").append(b.left).append(',').append(b.top).append(',')
                .append(b.right).append(',').append(b.bottom).append(']')
        }
    }

    private fun quote(text: String): String {
        val short = if (text.length <= MAX_TEXT) text else text.take(MAX_TEXT) + "…"
        return "\"" + short.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
    }

    /**
     * Finds the node that a tap on [query] hits: exact text or description matches first, then
     * substring matches, case-insensitive. Each match resolves to the node itself or its nearest
     * ancestor that takes the action. Throws when no node or more than one target matches.
     */
    fun match(nodes: List<UiNode>, query: String, long: Boolean): TapTarget {
        val matches = textMatches(nodes, query)
        if (matches.isEmpty()) {
            throw CommandException(ErrorCode.NO_MATCH, "No node matches \"$query\".")
        }
        val targets = matches.map { target(nodes, it, long) }.distinctBy { it.actionNode?.id ?: (-1 - it.matched.id) }
        if (targets.size > 1) {
            val candidates = targets.joinToString("\n") { line(it.actionNode ?: it.matched) }
            throw CommandException(ErrorCode.AMBIGUOUS, "${targets.size} nodes match \"$query\".\n$candidates")
        }
        return targets.single()
    }

    /** [actionNode] is null when no node in the ancestor chain takes the action: tap the center of [matched]. */
    data class TapTarget(val matched: UiNode, val actionNode: UiNode?)

    fun target(nodes: List<UiNode>, node: UiNode, long: Boolean): TapTarget {
        var current: UiNode? = node
        while (current != null) {
            if (if (long) current.longClickable else current.clickable) return TapTarget(node, current)
            current = current.parent?.let { nodes.getOrNull(it) }
        }
        return TapTarget(node, null)
    }

    /** Nodes whose text or description equals [query], or, if none does, contains it; case-insensitive. */
    fun textMatches(nodes: List<UiNode>, query: String): List<UiNode> {
        val wanted = query.trim().lowercase()
        if (wanted.isEmpty()) throw CommandException(ErrorCode.BAD_ARGS, "The text to match is empty.")
        fun labels(n: UiNode) = listOfNotNull(n.text, n.desc).map { it.trim().lowercase() }
        val exact = nodes.filter { n -> labels(n).any { it == wanted } }
        return exact.ifEmpty { nodes.filter { n -> labels(n).any { it.contains(wanted) } } }
    }

    /** The node [id] or its nearest scrollable ancestor; with no id, the largest scrollable node. */
    fun scrollTarget(nodes: List<UiNode>, id: Int?): UiNode {
        if (id == null) {
            return nodes.filter { it.scrollable }.maxByOrNull { it.bounds.area }
                ?: throw CommandException(ErrorCode.NOT_SCROLLABLE, "No node on the screen can scroll.")
        }
        var current: UiNode? = nodes.getOrNull(id)
            ?: throw CommandException(ErrorCode.STALE_NODE, "Node $id is not in the latest tree.")
        while (current != null) {
            if (current.scrollable) return current
            current = current.parent?.let { nodes.getOrNull(it) }
        }
        throw CommandException(ErrorCode.NOT_SCROLLABLE, "Node $id cannot scroll and is not inside a node that can.")
    }

    /**
     * Picks the scroll action for [direction] from the action ids a node offers. A node offers a
     * scroll action only while it can move that way, so a missing one means the end.
     */
    fun scrollChoice(offered: Set<Int>, direction: ScrollDirection): ScrollChoice {
        val directional = mapOf(
            ScrollDirection.UP to android.R.id.accessibilityActionScrollUp,
            ScrollDirection.DOWN to android.R.id.accessibilityActionScrollDown,
            ScrollDirection.LEFT to android.R.id.accessibilityActionScrollLeft,
            ScrollDirection.RIGHT to android.R.id.accessibilityActionScrollRight,
        )
        val forward = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        val backward = AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val linear = if (direction == ScrollDirection.DOWN || direction == ScrollDirection.RIGHT) forward else backward
        val usesDirectional = directional.values.any { it in offered }
        return when {
            directional.getValue(direction) in offered -> ScrollChoice.Action(directional.getValue(direction))
            // A node with directional actions offers the other axis too; forward/backward could move the wrong way.
            usesDirectional -> ScrollChoice.End
            linear in offered -> ScrollChoice.Action(linear)
            forward in offered || backward in offered -> ScrollChoice.End
            else -> ScrollChoice.Swipe
        }
    }

    /** A finger stroke across the middle half of [b] that moves the content in [direction]. */
    fun scrollSwipe(b: Bounds, direction: ScrollDirection): SwipeLine {
        val w = b.right - b.left
        val h = b.bottom - b.top
        val near = { start: Int, size: Int -> start + size / 4 }
        val far = { start: Int, size: Int -> start + size * 3 / 4 }
        return when (direction) {
            ScrollDirection.DOWN -> SwipeLine(b.centerX, far(b.top, h), b.centerX, near(b.top, h))
            ScrollDirection.UP -> SwipeLine(b.centerX, near(b.top, h), b.centerX, far(b.top, h))
            ScrollDirection.RIGHT -> SwipeLine(far(b.left, w), b.centerY, near(b.left, w), b.centerY)
            ScrollDirection.LEFT -> SwipeLine(near(b.left, w), b.centerY, far(b.left, w), b.centerY)
        }
    }
}
