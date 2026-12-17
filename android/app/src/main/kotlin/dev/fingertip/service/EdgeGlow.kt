package dev.fingertip.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Path
import android.graphics.PixelFormat
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityWindowInfo
import dev.fingertip.data.AgentState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

internal class EdgeGlow(service: AccessibilityService) {
    private val manager = service.getSystemService(WindowManager::class.java)
    private val view = EdgeGlowView(service).apply { alpha = 0f }
    private val params = LayoutParams(
        LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "Fingertip edge glow"
    }

    // A title or package name cannot distinguish our glow from an approval dialog.
    fun owns(window: AccessibilityWindowInfo): Boolean {
        if (!view.isAttachedToWindow || window.id < 0) return false
        val node = view.createAccessibilityNodeInfo()
        return try {
            node.windowId == window.id
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    fun tap(x: Int, y: Int, durationMs: Long) = view.tap(x, y, durationMs)

    fun trace(path: Path, durationMs: Long) = view.trace(path, durationMs)

    fun clearTrace() = view.clearTrace()

    suspend fun watch(approval: StateFlow<Boolean>) {
        try {
            combine(AgentState.control.working, approval) { working, reviewing ->
                when {
                    working == null -> State.Off
                    reviewing -> State.Review
                    else -> State.Active
                }
            }.distinctUntilChanged().collect { state ->
                if (state != State.Active) clearTrace()
                if (state == State.Off) {
                    if (view.parent != null) view.animate().alpha(0f).withEndAction { remove() }
                } else {
                    view.awaitingApproval = state == State.Review
                    if (view.parent == null) manager.addView(view, params)
                    view.animate().cancel()
                    view.animate().alpha(1f)
                }
            }
        } finally {
            view.animate().cancel()
            remove()
        }
    }

    private fun remove() {
        if (view.parent != null) manager.removeViewImmediate(view)
    }

    private enum class State { Off, Active, Review }
}
