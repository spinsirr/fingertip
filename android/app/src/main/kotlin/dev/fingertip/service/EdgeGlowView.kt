package dev.fingertip.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.SweepGradient
import android.os.Build
import android.view.RoundedCorner
import android.view.View
import android.view.WindowInsets
import android.view.animation.LinearInterpolator

internal class EdgeGlowView(context: Context) : View(context) {
    private val edge = Path()
    private val rotationMatrix = Matrix()
    private val dp = resources.displayMetrics.density
    private val active = SweepGradient(
        0f, 0f, intArrayOf(
            0xFF00B588.toInt(), 0xFF62FFD1.toInt(), 0xFF00D699.toInt(), 0xFF008C84.toInt(),
            0xFF00D6C0.toInt(), 0xFF95FFE2.toInt(), 0xFF00CD80.toInt(), 0xFF00B588.toInt(),
        ), null,
    )
    private val approval = SweepGradient(
        0f, 0f, intArrayOf(
            0xFFED8500.toInt(), 0xFFFFE488.toInt(), 0xFFFFB607.toInt(), 0xFFDB6800.toInt(),
            0xFFFFAC16.toInt(), 0xFFFFED9C.toInt(), 0xFFFFBD0E.toInt(), 0xFFED8500.toInt(),
        ), null,
    )
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 4f * dp
    }
    private val motion = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 7200L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }

    var awaitingApproval: Boolean = false
        set(value) {
            field = value
            glow.setShadowLayer(10f * dp, 0f, 0f, if (value) 0xFFFF9400.toInt() else 0xFF00D695.toInt())
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        awaitingApproval = false
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && ValueAnimator.areAnimatorsEnabled()) motion.start() else motion.cancel()
    }

    override fun onDetachedFromWindow() {
        motion.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            insets?.displayCutout?.cutoutPath?.let { edge.op(it, Path.Op.DIFFERENCE) }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        rotationMatrix.setRotate(motion.animatedFraction * 360f)
        rotationMatrix.postScale(width / 2f, height / 2f)
        rotationMatrix.postTranslate(width / 2f, height / 2f)
        val gradient = if (awaitingApproval) approval else active
        gradient.setLocalMatrix(rotationMatrix)
        glow.shader = gradient

        canvas.drawPath(edge, glow)
    }
}
