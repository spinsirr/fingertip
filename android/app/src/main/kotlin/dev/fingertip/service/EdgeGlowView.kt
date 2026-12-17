package dev.fingertip.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Shader
import android.os.Build
import android.view.RoundedCorner
import android.view.View
import android.view.WindowInsets
import android.view.animation.LinearInterpolator
import androidx.core.animation.doOnEnd
import androidx.core.graphics.withClip

internal class EdgeGlowView(context: Context) : View(context) {
    private val edge = Path()
    private val dp = resources.displayMetrics.density
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * dp
    }
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trail = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7f * dp
        strokeCap = Paint.Cap.ROUND
        shader = LinearGradient(0f, 0f, 1f, 0f, 0x0064FFD0, 0xFF64FFD0.toInt(), Shader.TileMode.CLAMP)
    }
    private val route = PathMeasure()
    private val segment = Path()
    private val gradient = Matrix()
    private val unitLine = floatArrayOf(0f, 0f, 1f, 0f)
    private val endpoints = FloatArray(4)
    private val point = FloatArray(2)
    private var travelMs = 0L
    private val motion = ValueAnimator.ofFloat(0f, 1f).apply {
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
        doOnEnd {
            route.setPath(null, false)
            segment.rewind()
            point.fill(0f)
            endpoints.fill(0f)
            invalidate()
        }
    }

    var awaitingApproval = false
        set(value) {
            field = value
            glow.color = if (value) 0xFFECC180.toInt() else 0xFF48E3AF.toInt()
            glow.setShadowLayer(11f * dp, 0f, 0f, if (value) 0x4DE7A443 else 0x5500D695)
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        awaitingApproval = false
    }

    fun tap(x: Int, y: Int, durationMs: Long) {
        clearTrace()
        if (awaitingApproval || !ValueAnimator.areAnimatorsEnabled()) return
        point[0] = x.toFloat()
        point[1] = y.toFloat()
        animateTrace(maxOf(durationMs, RING_MS))
    }

    fun trace(path: Path, durationMs: Long) {
        clearTrace()
        if (awaitingApproval || !ValueAnimator.areAnimatorsEnabled()) return
        route.setPath(path, false)
        if (route.length > 0f) animateTrace(durationMs)
    }

    private fun animateTrace(durationMs: Long) {
        travelMs = durationMs
        motion.duration = travelMs + if (route.length > 0f) TRAIL_FADE_MS else RING_FADE_MS
        motion.start()
    }

    fun clearTrace() {
        motion.cancel()
    }

    override fun onDetachedFromWindow() {
        clearTrace()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (oldw != 0 || oldh != 0) clearTrace()
        updateEdge(rootWindowInsets)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        updateEdge(insets)
        return insets
    }

    private fun updateEdge(insets: WindowInsets?) {
        edge.rewind()
        val radii = FloatArray(8)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && insets != null) {
            for (corner in RoundedCorner.POSITION_TOP_LEFT..RoundedCorner.POSITION_BOTTOM_LEFT) {
                val radius = insets.getRoundedCorner(corner)?.radius?.toFloat() ?: 0f
                radii[corner * 2] = radius
                radii[corner * 2 + 1] = radius
            }
        }
        edge.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radii, Path.Direction.CW)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // The display clips the outer half of straight strokes but leaves it visible at corners.
        canvas.withClip(edge) { drawPath(edge, glow) }
        if (!motion.isRunning || awaitingApproval) return
        val elapsed = motion.animatedFraction * motion.duration
        val opacity = ((motion.duration - elapsed) / (motion.duration - travelMs)).coerceIn(0f, 1f)
        if (route.length > 0f) {
            val distance = route.length * (elapsed / travelMs).coerceAtMost(1f)
            val start = (distance - 148f * dp).coerceAtLeast(0f)
            route.getPosTan(distance, point, null)
            segment.rewind()
            if (route.getSegment(start, distance, segment, true)) {
                route.getPosTan(start, endpoints, null)
                endpoints[2] = point[0]
                endpoints[3] = point[1]
                gradient.setPolyToPoly(unitLine, 0, endpoints, 0, 2)
                trail.shader.setLocalMatrix(gradient)
                trail.alpha = (255 * opacity).toInt()
                canvas.drawPath(segment, trail)
            }
        } else {
            val progress = (elapsed / RING_MS).coerceAtMost(1f)
            val radius = (8f + 27f * progress + 9f * (1f - opacity)) * dp
            marker.style = Paint.Style.FILL
            marker.color = 0xFF48E3AF.toInt()
            marker.alpha = (48 * opacity).toInt()
            canvas.drawCircle(point[0], point[1], radius, marker)
            marker.style = Paint.Style.STROKE
            marker.strokeWidth = 2f * dp
            marker.color = 0xFF42F4B9.toInt()
            marker.alpha = (255 * opacity).toInt()
            canvas.drawCircle(point[0], point[1], radius, marker)
        }
        marker.style = Paint.Style.FILL
        marker.color = Color.WHITE
        marker.alpha = (255 * opacity).toInt()
        canvas.drawCircle(point[0], point[1], 8.5f * dp, marker)
        marker.color = 0xFF56FFC8.toInt()
        marker.alpha = (255 * opacity).toInt()
        canvas.drawCircle(point[0], point[1], 6.5f * dp, marker)
    }

    private companion object {
        const val RING_MS = 468L
        const val RING_FADE_MS = 416L
        const val TRAIL_FADE_MS = 338L
    }
}
