package dev.fingertip.ui.components

import android.view.ViewConfiguration
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.LayoutDirection

@Composable
internal fun Modifier.fadingVerticalScroll(): Modifier {
    val state = rememberScrollState()
    return fadingEdges(state).verticalScroll(state)
}

@Composable
internal fun Modifier.fadingEdges(state: ScrollableState, orientation: Orientation = Orientation.Vertical): Modifier {
    val length = ViewConfiguration.get(LocalContext.current).scaledFadingEdgeLength.toFloat()
    return graphicsLayer {
        compositingStrategy = if (state.canScrollBackward || state.canScrollForward) {
            CompositingStrategy.Offscreen
        } else {
            CompositingStrategy.Auto
        }
    }.drawWithCache {
        val horizontal = orientation == Orientation.Horizontal
        val reversed = horizontal && layoutDirection == LayoutDirection.Rtl
        val edge = if (horizontal) Offset(length, 0f) else Offset(0f, length)
        val end = Offset(size.width, size.height)
        val colors = listOf(Color.Black, Color.Transparent)
        val leading = Brush.linearGradient(colors, Offset.Zero, edge)
        val trailing = Brush.linearGradient(colors, end, end - edge)
        onDrawWithContent {
            drawContent()
            if (state.canScrollBackward) drawRect(if (reversed) trailing else leading, blendMode = BlendMode.DstOut)
            if (state.canScrollForward) drawRect(if (reversed) leading else trailing, blendMode = BlendMode.DstOut)
        }
    }
}
