package dev.fingertip.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import dev.fingertip.R

/** One color set for each state: the ground, three background shapes, and the text on the glass. */
class Palette(
    val ground: Color,
    val shapeA: Color,
    val shapeB: Color,
    val shapeC: Color,
    val text: Color,
    val muted: Color,
)

val SetupColors = Palette(Color(0xFF26215C), Color(0xFF534AB7), Color(0xFF7F77DD), Color(0xFF3C3489), Color(0xFFEEEDFE), Color(0xFFCECBF6))
val WaitingColors = Palette(Color(0xFF412402), Color(0xFFBA7517), Color(0xFFEF9F27), Color(0xFF854F0B), Color(0xFFFAEEDA), Color(0xFFFAC775))
val ConnectedColors = Palette(Color(0xFF04342C), Color(0xFF1D9E75), Color(0xFF5DCAA5), Color(0xFF0F6E56), Color(0xFFE1F5EE), Color(0xFF9FE1CB))
val PausedColors = Palette(Color(0xFF2C2C2A), Color(0xFF5F5E5A), Color(0xFF888780), Color(0xFF444441), Color(0xFFF1EFE8), Color(0xFFD3D1C7))
val AttentionColors = Palette(Color(0xFF501313), Color(0xFFE24B4A), Color(0xFFF09595), Color(0xFFA32D2D), Color(0xFFFCEBEB), Color(0xFFF7C1C1))

private val GlassShape = RoundedCornerShape(28.dp)
private val GlassEdge = Color.White.copy(alpha = 0.22f)

/** The colored ground and shapes that the glass cards blur. Colors move to the new state with a spring. */
@Composable
fun GlassBackdrop(target: Palette, content: @Composable (HazeState, Palette) -> Unit) {
    val haze = rememberHazeState()
    @Composable
    fun animated(color: Color) = animateColorAsState(color, spring(stiffness = 200f), label = "palette").value
    val palette = Palette(
        animated(target.ground), animated(target.shapeA), animated(target.shapeB),
        animated(target.shapeC), animated(target.text), animated(target.muted),
    )
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().hazeSource(haze).background(palette.ground)) {
            Box(Modifier.offset((-80).dp, 40.dp).size(300.dp).background(palette.shapeA, RoundedCornerShape(42, 58, 63, 37)))
            Box(Modifier.offset(170.dp, 150.dp).size(260.dp).background(palette.shapeB, CircleShape))
            Box(Modifier.offset(40.dp, 520.dp).size(340.dp).background(palette.shapeC, RoundedCornerShape(60, 40, 35, 65)))
        }
        content(haze, palette)
    }
}

// The ground color under the white tint keeps text readable where a light shape sits behind the glass.
@Composable
fun Modifier.glass(haze: HazeState, ground: Color, shape: Shape = GlassShape): Modifier {
    val style = remember(ground) {
        HazeBlurStyle {
            blurRadius(32.dp)
            colorEffects(
                listOf(
                    HazeColorEffect.tint(ground.copy(alpha = 0.45f)),
                    HazeColorEffect.tint(Color.White.copy(alpha = 0.08f)),
                ),
            )
            fallbackColorEffect(HazeColorEffect.tint(ground.copy(alpha = 0.8f)))
        }
    }
    return clip(shape).hazeBlur(HazeInput.Sources(haze), style).border(1.dp, GlassEdge, shape)
}

@Composable
fun GlassCard(haze: HazeState, palette: Palette, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().glass(haze, palette.ground).padding(horizontal = 18.dp, vertical = 10.dp)) { content() }
}

@Composable
fun GlassText(haze: HazeState, palette: Palette, text: String) {
    GlassCard(haze, palette) { Text(text, color = palette.text, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(vertical = 4.dp)) }
}

@Composable
fun StepRow(
    palette: Palette,
    number: Int,
    title: String,
    subtitle: String,
    done: Boolean,
    button: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val mark = Modifier.size(28.dp)
        if (done) {
            Box(mark.background(palette.text, CircleShape), contentAlignment = Alignment.Center) {
                Text("✓", color = palette.ground, fontSize = 14.sp)
            }
        } else {
            Box(mark.border(1.5.dp, palette.text, CircleShape), contentAlignment = Alignment.Center) {
                Text(number.toString(), color = palette.text, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.text, fontSize = 15.sp)
            Text(subtitle, color = palette.muted, fontSize = 13.sp)
        }
        if (!done) {
            Spacer(Modifier.width(8.dp))
            button()
        }
    }
}

@Composable
fun ActionButton(
    palette: Palette,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    wide: Boolean = false,
    @DrawableRes icon: Int? = null,
    modifier: Modifier = Modifier,
) {
    ActionButton(palette, onClick, if (wide) modifier.fillMaxWidth().height(52.dp) else modifier, enabled) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        }
        Text(label, fontSize = if (wide) 16.sp else 14.sp)
    }
}

@Composable
fun ActionButton(
    palette: Palette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    TextButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactions,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (pressed) Color.White.copy(alpha = 0.14f) else Color.Transparent,
            contentColor = palette.text,
            disabledContentColor = palette.text.copy(alpha = 0.4f),
        ),
        content = content,
    )
}

@Composable
fun ConfirmationDialog(
    palette: Palette,
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier.fillMaxWidth()
                .background(palette.ground, RoundedCornerShape(24.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = palette.text, fontSize = 22.sp, fontWeight = FontWeight.Medium)
            Text(message, color = palette.text, fontSize = 15.sp, lineHeight = 22.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton(palette, stringResource(R.string.activity_cancel), onCancel, wide = true, modifier = Modifier.weight(1f))
                ActionButton(palette, confirmLabel, onConfirm, wide = true, modifier = Modifier.weight(1f))
            }
        }
    }
}
