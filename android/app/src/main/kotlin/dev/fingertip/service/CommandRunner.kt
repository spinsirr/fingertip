package dev.fingertip.service

import android.accessibilityservice.AccessibilityService
import dev.fingertip.R
import android.os.Build
import android.view.accessibility.AccessibilityWindowInfo
import dev.fingertip.data.AgentState
import dev.fingertip.data.BlockRules
import dev.fingertip.data.BlockedApps
import dev.fingertip.data.ErrorCode
import dev.fingertip.data.Protocol
import dev.fingertip.mcp.DirectMcp
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.roundToInt

/** [message] is one or more full sentences; the code identifies the error for the MCP client. */
open class CommandException(val code: ErrorCode, message: String) : Exception(message)

/**
 * A blocked app kept the command out. [withheld] is the answer the agent still gets: a `ui_tree` answers
 * with the header line only, all other commands fail.
 */
class BlockedAppException(val packageName: String, val withheld: JSONObject? = null) :
    CommandException(ErrorCode.BLOCKED_APP, "This app is not allowed on this phone.")

/**
 * Runs protocol commands. Call [run] and [onEvent] on the main thread.
 * While a window of a blocked app is on screen, the agent gets no screen content: [run] refuses the
 * command, and every tree, the one after an action too, has only its header line.
 */
class CommandRunner(private val service: AccessibilityService) {
    private var tree: List<UiNode> = emptyList()
    private var infos: List<AccessibilityNodeInfo> = emptyList()

    // Only the in-flight action receives accessibility events.
    private val settling = mutableSetOf<Channel<String>>()

    private val display: Display =
        service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

    // A window context gives correct metrics for the current rotation without an Activity.
    private val windowManager: WindowManager = service
        .createWindowContext(display, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
        .getSystemService(WindowManager::class.java)

    private val keyguard = service.getSystemService(KeyguardManager::class.java)
    private val lockScreen = LockScreen(service)
    private val approval = PhoneApproval(service)
    private val glow = EdgeGlow(service)
    private var running = false
    private var windowId: Int? = null

    internal suspend fun watchGlow() = glow.watch(approval.showing)

    private fun requireControl() {
        if (AgentState.control.working.value == null) throw CommandException(ErrorCode.PAUSED, "Control ended.")
        if (keyguard.isKeyguardLocked) throw CommandException(ErrorCode.LOCKED, "The phone is locked.")
    }

    suspend fun run(name: String, args: JSONObject): JSONObject {
        // In particular no second request may inspect, dismiss or accept an approval dialog.
        if (running) throw CommandException(ErrorCode.BUSY, "A command is still running.")
        running = true
        try {
            if (keyguard.isKeyguardLocked) {
                clearTree()
                return lockScreen.read(name, header())
            }
            requireControl()
            if (ScreenPrivacy.restricted(args.optString("text")) || ScreenPrivacy.restricted(args.optString("untilText"))) sensitive()
            BlockRules.blockedBy(name, args.optString("package").ifEmpty { null }, { onScreen() }, BlockedApps::isBlocked)?.let {
                throw BlockedAppException(it, if (name == "ui_tree") JSONObject().put("tree", withheldTree()) else null)
            }
            if (name in CONTENT_ACTIONS) {
                val old = tree
                val oldWindow = windowId
                readTree(false)
                if (tree.isEmpty()) sensitive()
                if ((args.has("id") || args.has("nodeId")) && (oldWindow != windowId || old != tree)) stale()
            }
            val result = dispatch(name, args)
            requireControl()
            if (name == "screenshot" && (service.rootInActiveWindow?.windowId != windowId ||
                    BlockedApps.isBlocked(service.rootInActiveWindow?.packageName?.toString().orEmpty()))) sensitive()
            return result
        } catch (e: Exception) {
            clearTree()
            throw e
        } finally {
            running = false
        }
    }

    private fun stale(): Nothing = throw CommandException(ErrorCode.STALE_NODE, "The screen changed. The action was stopped.")

    private suspend fun confirm(message: String, image: Bitmap? = null) {
        requireControl()
        val before = tree
        val id = windowId ?: sensitive()
        val app = header().packageName ?: sensitive()
        if (BlockedApps.isBlocked(app)) sensitive()
        approval.request(app, message, image)
        requireControl()
        readTree(false)
        if (windowId != id || header().packageName != app || before != tree) stale()
    }

    private suspend fun dispatch(name: String, args: JSONObject): JSONObject = when (name) {
        "screenshot" -> screenshot(args.optInt("maxSide", 1280), args.optBoolean("marks", false))
        "ui_tree" -> JSONObject().put("tree", readTree(args.optBoolean("bounds", false)))
        "tap" -> act { tap(args) }
        "swipe" -> act {
            val x1 = args.int("x1")
            val y1 = args.int("y1")
            val x2 = args.int("x2")
            val y2 = args.int("y2")
            val duration = args.optInt("ms", SCROLL_SWIPE_MS.toInt()).toLong()
            if (ownerReview() || ScreenPrivacy.confirmAt(tree, x1, y1, ::resourceName)) {
                confirm(service.getString(R.string.review_swipe, x1, y1, x2, y2))
            }
            gesture(Path().apply {
                moveTo(x1.toFloat(), y1.toFloat())
                lineTo(x2.toFloat(), y2.toFloat())
            }, duration)
            JSONObject()
        }
        "scroll" -> scroll(args)
        "type" -> act { type(args.text(), if (args.has("nodeId")) args.int("nodeId") else null) }
        "key" -> act { key(Protocol.requireString(args, "key")) }
        "launch" -> {
            val packageName = Protocol.requireString(args, "package")
            val alreadyInFront = service.rootInActiveWindow?.packageName?.toString() == packageName
            val result = act(waitForPackage = if (alreadyInFront) null else packageName) { launch(packageName) }
            // startActivity does not report a refused background start, so check what is in front.
            val inFront = service.rootInActiveWindow?.packageName?.toString()
            if (inFront != packageName) {
                throw CommandException(
                    ErrorCode.LAUNCH_BLOCKED,
                    "The requested app did not open.",
                )
            }
            result
        }
        "list_apps" -> withContext(Dispatchers.IO) { listApps() }
        else -> throw CommandException(ErrorCode.UNSUPPORTED, "This app version has no command \"$name\".")
    }

    fun onEvent(event: AccessibilityEvent) {
        if (settling.isEmpty()) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            -> {
                val packageName = event.packageName?.toString().orEmpty()
                for (channel in settling) channel.trySend(packageName)
            }
        }
    }

    /** Plain words for the Recent actions list. Never throws: bad arguments fail later in [run]. */
    fun describe(name: String, args: JSONObject): String = when (name) {
        "screenshot" -> service.getString(R.string.action_screenshot)
        "ui_tree" -> service.getString(R.string.action_ui_tree)
        "tap" -> service.getString(if (args.optBoolean("long")) R.string.action_long_press_item else R.string.action_tap_item)
        "swipe" -> service.getString(R.string.action_swipe)
        "scroll" -> service.getString(R.string.action_scroll)
        "type" -> service.getString(R.string.action_type)
        "key" -> when (args.optString("key")) {
            "back" -> service.getString(R.string.action_key_back)
            "home" -> service.getString(R.string.action_key_home)
            "recents" -> service.getString(R.string.action_key_recents)
            "notifications" -> service.getString(R.string.action_key_notifications)
            else -> service.getString(R.string.action_key_other)
        }
        "launch" -> service.getString(R.string.action_launch, BlockedApps.label(args.optString("package")))
        "list_apps" -> service.getString(R.string.action_list_apps)
        else -> service.getString(R.string.action_unknown)
    }

    private fun screenSize(): Rect = windowManager.maximumWindowMetrics.bounds

    private fun header(): ScreenHeader {
        val bounds = screenSize()
        return ScreenHeader(
            packageName = if (keyguard.isKeyguardLocked) null else service.rootInActiveWindow?.packageName?.toString(),
            width = bounds.width(),
            height = bounds.height(),
            rotation = display.rotation * 90,
            locked = service.getSystemService(KeyguardManager::class.java).isKeyguardLocked,
        )
    }

    /**
     * Runs [action], then waits until no window event came for [QUIET_MS], or until the first event
     * from [waitForPackage] and then the quiet time. Returns the action's data plus the new tree.
     */
    private suspend fun act(waitForPackage: String? = null, action: suspend () -> JSONObject): JSONObject {
        val events = Channel<String>(Channel.UNLIMITED)
        settling.add(events)
        try {
            val data = action()
            return data.put("settled", settle(events, waitForPackage)).put("tree", readTree(false))
        } finally {
            settling.remove(events)
            events.close()
        }
    }

    private suspend fun settle(events: Channel<String>, waitForPackage: String?): Boolean {
        val deadline = SystemClock.uptimeMillis() + SETTLE_CAP_MS
        var waiting = waitForPackage
        while (true) {
            val left = deadline - SystemClock.uptimeMillis()
            if (left <= 0) return false
            val timeout = if (waiting == null) minOf(QUIET_MS, left) else left
            val packageName = withTimeoutOrNull(timeout) { events.receive() }
                ?: return waiting == null && timeout == QUIET_MS
            if (packageName == waiting) waiting = null
        }
    }

    private suspend fun screenshot(maxSide: Int, marks: Boolean): JSONObject {
        if (maxSide <= 0) throw CommandException(ErrorCode.BAD_ARGS, "maxSide must be positive, got $maxSide.")
        // A full display capture can contain the keyboard, notifications or a second app.
        if (Build.VERSION.SDK_INT < 34) throw CommandException(ErrorCode.SECURE_WINDOW, "Window capture requires Android 14.")
        val id = windowId ?: sensitive()
        val nodes = tree
        val fields = nodes.filter { it.editable }.map { it.bounds }
        fun windowBounds(): Rect {
            val window = service.windows.singleOrNull { it.id == id } ?: sensitive()
            return Rect().also(window::getBoundsInScreen)
        }
        val frame = if (fields.isEmpty()) null else windowBounds()
        val treeText = if (marks) UiTree.format(header(), nodes, false) else null
        val result = suspendCancellableCoroutine { cont ->
            service.takeScreenshotOfWindow(
                id, service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) =
                        cont.resume(screenshot) { _, value, _ -> value.hardwareBuffer.close() }
                    override fun onFailure(errorCode: Int) = cont.resumeWithException(screenshotError(errorCode))
                },
            )
        }
        val source = result.hardwareBuffer.use { buffer ->
            requireControl()
            readTree(false)
            if (windowId != id || nodes != tree || (frame != null && frame != windowBounds())) stale()
            val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                ?: throw CommandException(ErrorCode.ACTION_FAILED, "The screenshot buffer could not be read.")
            try {
                hardware.copy(Bitmap.Config.ARGB_8888, fields.isNotEmpty())
            } finally {
                hardware.recycle()
            }
        }
        try {
            if (frame != null) ScreenPrivacy.maskFields(source, frame, fields)
            AgentState.control.authorizeScreenshots {
                confirm(service.getString(R.string.review_screenshot), source)
            }
            requireControl()
            return withContext(Dispatchers.Default) {
                val scale = minOf(1.0, maxSide.toDouble() / max(source.width, source.height))
                val width = (source.width * scale).roundToInt().coerceAtLeast(1)
                val height = (source.height * scale).roundToInt().coerceAtLeast(1)
                val scaled = if (scale < 1.0) Bitmap.createScaledBitmap(source, width, height, true) else source
                val screenScale = width.toDouble() / screenSize().width()
                val image = if (treeText == null) scaled else scaled.copy(Bitmap.Config.ARGB_8888, true).also {
                    drawMarks(it, nodes, screenScale)
                }
                val out = ByteArrayOutputStream()
                check(image.compress(Bitmap.CompressFormat.JPEG, 80, out)) { "JPEG compression failed" }
                if (image !== scaled) image.recycle()
                if (scaled !== source) scaled.recycle()
                JSONObject()
                    .put("jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                    .put("width", width)
                    .put("height", height)
                    .put("scale", screenScale)
                    .apply { if (treeText != null) put("tree", treeText) }
            }
        } finally {
            source.recycle()
        }
    }

    /** Draws each node's box and an id label on [bitmap], which is [scale] times the screen size. */
    private fun drawMarks(bitmap: Bitmap, nodes: List<UiNode>, scale: Double) {
        val canvas = Canvas(bitmap)
        val textSize = max(12f, minOf(bitmap.width, bitmap.height) * 0.024f)
        val pad = (textSize * 0.25f).roundToInt()
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.textSize = textSize
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
        }
        val labelHeight = (textPaint.fontMetrics.descent - textPaint.fontMetrics.ascent).roundToInt() + 2 * pad
        fun scaled(b: Bounds) = Bounds(
            (b.left * scale).roundToInt(),
            (b.top * scale).roundToInt(),
            (b.right * scale).roundToInt(),
            (b.bottom * scale).roundToInt(),
        )
        val boxes = nodes.map { scaled(it.bounds) }
        val sizes = nodes.map { (textPaint.measureText(it.id.toString()).roundToInt() + 2 * pad) to labelHeight }
        val textBoxes = nodes.filter { !it.text.isNullOrEmpty() }.map { scaled(it.bounds) }
        val labels = Marks.place(boxes, sizes, textBoxes, bitmap.width, bitmap.height)
        val stroke = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = max(2f, textSize / 8)
        }
        for ((node, b) in nodes.zip(boxes)) {
            stroke.color = Marks.color(node.id)
            canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), stroke)
        }
        val fill = Paint()
        for ((node, label) in nodes.zip(labels)) {
            fill.color = Marks.color(node.id)
            canvas.drawRect(label.left.toFloat(), label.top.toFloat(), label.right.toFloat(), label.bottom.toFloat(), fill)
            canvas.drawText(
                node.id.toString(),
                (label.left + pad).toFloat(),
                label.top + pad - textPaint.fontMetrics.ascent,
                textPaint,
            )
        }
    }

    private fun screenshotError(code: Int): CommandException {
        if (code == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
            return CommandException(ErrorCode.SECURE_WINDOW, "The screen shows a window that blocks screenshots.")
        }
        val reason = when (code) {
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> "internal error"
            AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "no accessibility access"
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "called again too soon (min 333 ms apart)"
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "invalid display"
            AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> "invalid window"
            else -> "error code $code"
        }
        return CommandException(ErrorCode.ACTION_FAILED, "takeScreenshot failed: $reason.")
    }

    // Never traverse the IME, notification shade, status bar or a background task as an app.
    private fun appRoots(): List<AccessibilityNodeInfo> = service.windows
        .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .map { it.root ?: sensitive() }

    private fun onScreen(roots: List<AccessibilityNodeInfo> = appRoots()): List<String> =
        (roots + listOfNotNull(service.rootInActiveWindow)).map { it.packageName?.toString() ?: sensitive() }.distinct()

    fun clearTree() {
        windowId = null
        tree = emptyList()
        infos = emptyList()
    }

    private fun withheldTree(): String {
        clearTree()
        return UiTree.withheld(header().copy(packageName = null))
    }

    /**
     * Reads the active app window and replaces the node ids. With a blocked app on
     * screen, the tree is empty and the text is [withheldTree].
     */
    private fun readTree(withBounds: Boolean): String {
        clearTree()
        requireControl()
        val roots = appRoots()
        val active = service.rootInActiveWindow ?: throw CommandException(ErrorCode.NO_WINDOW, "No active app.")
        onScreen(roots).firstOrNull(BlockedApps::isBlocked)?.let { return withheldTree() }
        val root = roots.singleOrNull { it.windowId == active.windowId } ?: sensitive()
        val app = root.packageName?.toString() ?: sensitive()
        if (BlockedApps.isBlocked(app)) return withheldTree()
        val session = DirectMcp.active.value
        if (app == service.packageName && session?.auth?.window?.value != null) sensitive()
        val listed = ArrayList<UiNode>()
        val found = ArrayList<AccessibilityNodeInfo>()
        val rect = Rect()
        fun walk(node: AccessibilityNodeInfo, parent: Int?, depth: Int) {
            if (node.isVisibleToUser && (node.packageName?.toString() != app || ScreenPrivacy.restricted(node) ||
                    session?.token?.let { node.text?.contains(it) == true || node.contentDescription?.contains(it) == true } == true)) sensitive()
            var childParent = parent
            var childDepth = depth
            if (node.isVisibleToUser && isListed(node)) {
                node.getBoundsInScreen(rect)
                val id = listed.size
                listed.add(
                    UiNode(
                        id = id,
                        parent = parent,
                        depth = depth,
                        cls = node.className?.toString()?.substringAfterLast('.')?.ifEmpty { null } ?: "View",
                        text = if (node.isEditable || node.isShowingHintText) null else node.text?.toString(),
                        desc = node.contentDescription?.toString(),
                        hint = node.hintText?.toString(),
                        clickable = node.isClickable,
                        longClickable = node.isLongClickable,
                        editable = node.isEditable,
                        scrollable = node.isScrollable,
                        checkable = node.isCheckable,
                        checked = node.isChecked,
                        focused = node.isFocused,
                        enabled = node.isEnabled,
                        bounds = Bounds(rect.left, rect.top, rect.right, rect.bottom),
                    ),
                )
                found.add(node)
                childParent = id
                childDepth = depth + 1
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { walk(it, childParent, childDepth) }
            }
        }
        walk(root, null, 0)
        requireControl()
        if (service.rootInActiveWindow?.windowId != root.windowId || BlockedApps.isBlocked(app)) stale()
        windowId = root.windowId
        tree = listed
        infos = found
        return UiTree.format(header(), listed, withBounds)
    }

    private fun isListed(node: AccessibilityNodeInfo): Boolean =
        !node.text.isNullOrEmpty() || !node.contentDescription.isNullOrEmpty() ||
            node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable || node.isCheckable

    private suspend fun tapAt(x: Int, y: Int, durationMs: Long) {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        gesture(path, durationMs) { glow.tap(x, y, durationMs) }
    }

    private suspend fun gesture(
        path: Path,
        durationMs: Long,
        onDispatched: () -> Unit = { glow.trace(path, durationMs) },
    ) {
        requireControl()
        if (service.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD ||
                (it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && !glow.owns(it)) }) sensitive()
        val area = Rect()
        val root = service.rootInActiveWindow ?: sensitive()
        if (root.windowId != windowId || BlockedApps.isBlocked(root.packageName.toString())) sensitive()
        root.getBoundsInScreen(area)
        val bounds = android.graphics.RectF()
        path.computeBounds(bounds, true)
        if (bounds.left < area.left || bounds.top < area.top || bounds.right >= area.right || bounds.bottom >= area.bottom) sensitive()
        if (durationMs > 1500) throw CommandException(ErrorCode.BAD_ARGS, "Gestures must finish in 1500 ms.")
        if (durationMs <= 0) throw CommandException(ErrorCode.BAD_ARGS, "ms must be positive, got $durationMs.")
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        suspendCancellableCoroutine { cont ->
            val dispatched = service.dispatchGesture(
                description,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription) = cont.resume(Unit)
                    override fun onCancelled(gestureDescription: GestureDescription) {
                        if (cont.isActive) glow.clearTrace()
                        cont.resumeWithException(CommandException(ErrorCode.ACTION_FAILED, "The system cancelled the gesture."))
                    }
                },
                null,
            )
            if (!dispatched) {
                cont.resumeWithException(CommandException(ErrorCode.ACTION_FAILED, "dispatchGesture refused the gesture."))
            } else if (cont.isActive) {
                onDispatched()
            }
        }
    }

    private fun node(id: Int): AccessibilityNodeInfo {
        val node = infos.getOrNull(id)
            ?: throw CommandException(ErrorCode.STALE_NODE, "Node $id is not in the latest tree.")
        if (!node.refresh()) throw CommandException(ErrorCode.STALE_NODE, "Node $id is no longer on the screen.")
        verifyTarget(node)
        return node
    }

    private fun verifyTarget(node: AccessibilityNodeInfo) {
        requireControl()
        if (!node.isVisibleToUser || node.windowId != windowId || BlockedApps.isBlocked(node.packageName.toString()) ||
            ScreenPrivacy.restricted(node)) sensitive()
    }

    private fun ownerReview(): Boolean = BlockRules.requiresOwnerReview(header().packageName ?: sensitive())

    private fun resourceName(target: UiNode) = node(target.id).viewIdResourceName?.substringAfterLast('/')

    private suspend fun tap(args: JSONObject): JSONObject {
        val long = args.optBoolean("long", false)
        val defaultMs = if (long) LONG_PRESS_MS else TAP_MS
        val ms = args.optInt("ms", defaultMs).toLong()
        val hasPoint = args.has("x") || args.has("y")
        if (listOf(args.has("id"), args.has("text"), hasPoint).count { it } != 1) {
            throw CommandException(ErrorCode.BAD_ARGS, "Pass exactly one of id, text, or x and y.")
        }
        val review = if (long) R.string.review_long else R.string.review_tap
        if (hasPoint) {
            val x = args.int("x")
            val y = args.int("y")
            if (ownerReview() || ScreenPrivacy.confirmAt(tree, x, y, ::resourceName)) {
                confirm(service.getString(review, "($x, $y)"))
            }
            tapAt(x, y, ms)
            return JSONObject()
        }
        val target = if (args.has("id")) {
            val id = args.int("id")
            val node = tree.getOrNull(id)
                ?: throw CommandException(ErrorCode.STALE_NODE, "Node $id is not in the latest tree.")
            UiTree.target(tree, node, long)
        } else {
            if (tree.isEmpty()) readTree(false)
            UiTree.match(tree, args.text(), long)
        }
        val actionNode = target.actionNode
        val label = listOfNotNull(target.matched.text, target.matched.desc, actionNode?.text, actionNode?.desc)
            .distinct().joinToString(" ").trim()
        val navigation = actionNode != null && !actionNode.checkable &&
            header().packageName == service.packageName &&
            listOf(R.string.home, R.string.open_activity, R.string.menu_blocked_apps, R.string.settings,
                R.string.keep_connected, R.string.about_fingertip).any { service.getString(it) == label }
        val resource = resourceName(actionNode ?: target.matched)
        if ((ownerReview() && !navigation) || ScreenPrivacy.confirmTap(label, tree) ||
            (resource != null && ScreenPrivacy.confirmTap(resource, tree))) {
            confirm(service.getString(review, label.ifBlank { "item #${target.matched.id}" }.take(120)))
        }
        val info = node((actionNode ?: target.matched).id)
        val rect = Rect()
        info.getBoundsInScreen(rect)
        if (actionNode != null) {
            val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
            if (!info.performAction(action)) {
                val actionName = if (long) "ACTION_LONG_CLICK" else "ACTION_CLICK"
                throw CommandException(ErrorCode.ACTION_FAILED, "$actionName failed on node ${actionNode.id}.")
            }
            if (!rect.isEmpty && rect.intersect(screenSize())) {
                glow.tap(rect.centerX(), rect.centerY(), defaultMs.toLong())
            }
        } else {
            // Nothing in the chain takes the action (custom views, Compose canvases): tap its center like a finger.
            tapAt(rect.centerX(), rect.centerY(), ms)
        }
        // Without the id: the tree in the same result gives new ids.
        return JSONObject().put("target", UiTree.line(target.matched, withId = false))
    }

    private fun scrollPath(rect: Rect, direction: ScrollDirection): Path {
        val line = UiTree.scrollSwipe(Bounds(rect.left, rect.top, rect.right, rect.bottom), direction)
        return Path().apply {
            moveTo(line.x1.toFloat(), line.y1.toFloat())
            lineTo(line.x2.toFloat(), line.y2.toFloat())
        }
    }

    /**
     * Scrolls once, or with untilText up to [MAX_SCROLLS] times until a node matches. Stops early
     * when the node refuses the action or the tree does not change. Settles after each scroll.
     */
    private suspend fun scroll(args: JSONObject): JSONObject {
        val direction = when (val d = args.optString("direction")) {
            "up" -> ScrollDirection.UP
            "down" -> ScrollDirection.DOWN
            "left" -> ScrollDirection.LEFT
            "right" -> ScrollDirection.RIGHT
            else -> throw CommandException(ErrorCode.BAD_ARGS, "direction must be up, down, left or right, got \"$d\".")
        }
        val until = if (args.has("untilText")) args.text("untilText") else null
        val id = if (args.has("id")) args.int("id") else null
        // Without an id, pick from the screen as it is now, not from an older tree.
        if (id == null) readTree(false)
        val target = UiTree.scrollTarget(tree, id)
        val info = node(target.id)
        val events = Channel<String>(Channel.UNLIMITED)
        settling.add(events)
        try {
            var text = readTree(false)
            var settled = true
            var scrolls = 0
            var swiped = false
            var found: UiNode? = null
            val outcome: String
            while (true) {
                if (until != null) {
                    found = UiTree.textMatches(tree, until).firstOrNull()
                    if (found != null) {
                        outcome = "found"
                        break
                    }
                }
                if (scrolls == if (until == null) 1 else MAX_SCROLLS) {
                    outcome = if (until == null) "moved" else "limit"
                    break
                }
                if (!info.refresh()) {
                    throw CommandException(ErrorCode.STALE_NODE, "The scrolled node is no longer on the screen.")
                }
                if (tree.isEmpty()) sensitive()
                verifyTarget(info)
                val choice = UiTree.scrollChoice(info.actionList.map { it.id }.toSet(), direction)
                val rect = Rect()
                info.getBoundsInScreen(rect)
                val moved = when (choice) {
                    is ScrollChoice.Action -> info.performAction(choice.id).also { accepted ->
                        if (accepted && !rect.isEmpty && rect.intersect(screenSize())) {
                            glow.trace(scrollPath(rect, direction), SCROLL_SWIPE_MS)
                        }
                    }
                    ScrollChoice.End -> false
                    ScrollChoice.Swipe -> {
                        if (ownerReview()) {
                            val line = UiTree.scrollSwipe(Bounds(rect.left, rect.top, rect.right, rect.bottom), direction)
                            confirm(service.getString(R.string.review_swipe, line.x1, line.y1, line.x2, line.y2))
                        }
                        gesture(scrollPath(rect, direction), SCROLL_SWIPE_MS)
                        swiped = true
                        true
                    }
                }
                if (!moved) {
                    outcome = "end"
                    break
                }
                settled = settle(events, null)
                val before = tree
                text = readTree(false)
                // With a blocked app on screen the tree is withheld, and a next scroll could act in that app.
                if (tree.isEmpty() || tree == before || onScreen().any(BlockedApps::isBlocked)) {
                    outcome = "end"
                    break
                }
                scrolls++
            }
            val data = JSONObject()
                .put("target", UiTree.line(target, withId = false))
                .put("outcome", outcome)
                .put("scrolls", scrolls)
                .put("swiped", swiped)
                .put("settled", settled)
                .put("tree", text)
            found?.let { data.put("found", UiTree.line(it)) }
            return data
        } finally {
            settling.remove(events)
            events.close()
        }
    }

    private suspend fun type(text: String, nodeId: Int?): JSONObject {
        if (ownerReview()) confirm(service.getString(R.string.review_type))
        val target = if (nodeId != null) {
            node(nodeId)
        } else {
            service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: throw CommandException(ErrorCode.NOT_EDITABLE, "No text field has the input focus.")
        }
        verifyTarget(target)
        if (!target.isEditable) throw CommandException(ErrorCode.NOT_EDITABLE, "The target node is not editable.")
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) {
            throw CommandException(ErrorCode.ACTION_FAILED, "ACTION_SET_TEXT failed.")
        }
        return JSONObject()
    }

    private fun key(key: String): JSONObject {
        val action = when (key) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents", "notifications" -> sensitive()
            else -> throw CommandException(ErrorCode.BAD_ARGS, "Unknown key \"$key\".")
        }
        if (key != "home") {
            readTree(false)
            if (tree.isEmpty()) sensitive()
        }
        if (!service.performGlobalAction(action)) {
            throw CommandException(ErrorCode.ACTION_FAILED, "performGlobalAction($key) failed.")
        }
        return JSONObject()
    }

    private fun launch(packageName: String): JSONObject {
        val intent = service.packageManager.getLaunchIntentForPackage(packageName)
            ?: throw CommandException(ErrorCode.NOT_INSTALLED, "No app with a launcher screen has the package $packageName.")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        service.startActivity(intent)
        return JSONObject()
    }

    private fun listApps(): JSONObject {
        val pm = service.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = JSONArray()
        pm.queryIntentActivities(query, 0)
            .distinctBy { it.activityInfo.packageName }
            .filterNot { BlockedApps.isBlocked(it.activityInfo.packageName) }
            .sortedBy { it.activityInfo.packageName }
            .forEach {
                apps.put(
                    JSONObject()
                        .put("package", it.activityInfo.packageName)
                        .put("label", it.loadLabel(pm).toString()),
                )
            }
        return JSONObject().put("apps", apps)
    }

    private fun JSONObject.int(key: String): Int {
        val value = opt(key)
        if (value !is Number) throw CommandException(ErrorCode.BAD_ARGS, "Argument \"$key\" must be a number.")
        val asDouble = value.toDouble()
        if (asDouble != Math.floor(asDouble)) {
            throw CommandException(ErrorCode.BAD_ARGS, "Argument \"$key\" must be an integer.")
        }
        return value.toInt()
    }

    private fun JSONObject.text(key: String = "text"): String =
        opt(key) as? String ?: throw CommandException(ErrorCode.BAD_ARGS, "Argument \"$key\" must be a string.")

    private companion object {
        const val TAP_MS = 50
        const val LONG_PRESS_MS = 600
        const val QUIET_MS = 300L
        const val SETTLE_CAP_MS = 3_000L
        const val MAX_SCROLLS = 10
        const val SCROLL_SWIPE_MS = 300L
        val CONTENT_ACTIONS = setOf("tap", "swipe", "scroll", "type", "screenshot")
    }
}
