package dev.fingertip.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.chrisbanes.haze.HazeState
import dev.fingertip.R
import dev.fingertip.ui.components.ActionButton
import dev.fingertip.ui.components.GlassCard
import dev.fingertip.ui.components.Palette
import dev.fingertip.ui.components.fadingVerticalScroll

@Composable
internal fun KeepConnectedScreen(
    haze: HazeState,
    palette: Palette,
    state: MainUiState,
    onOpen: (ConnectionSetting) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val device = state.device
    val app = stringResource(R.string.app_name)
    val installed = device.tailscale != Tailscale.Missing
    var explain by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.keep_connected), color = palette.text,
                fontSize = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(start = 6.dp),
            )
            ActionButton(palette, stringResource(R.string.connection_done), onClose)
        }
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fadingVerticalScroll(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                stringResource(R.string.connection_intro), color = palette.muted, fontSize = 14.sp, lineHeight = 21.sp,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            GlassCard(haze, palette) {
                SectionTitle("Tailscale", palette)
                val label = when (device.tailscale) {
                    Tailscale.Missing -> R.string.connection_install
                    Tailscale.Off -> R.string.connection_off
                    Tailscale.On -> R.string.connection_on
                }
                CheckRow(palette, stringResource(label), device.tailscale == Tailscale.On,
                    action = if (installed) R.string.connection_settings else R.string.connection_get,
                ) { onOpen(ConnectionSetting.Tailscale) }
                if (installed) {
                    if (device.xiaomi) AutostartRow(palette, "Tailscale", onOpen)
                    BatteryRow(palette, device.tailscaleIgnoringBattery, device.xiaomi) {
                        onOpen(ConnectionSetting.TailscaleBattery)
                    }
                }
            }
            GlassCard(haze, palette) {
                SectionTitle(app, palette)
                CheckRow(palette, stringResource(R.string.connection_access), state.serviceRunning) {
                    onOpen(ConnectionSetting.Accessibility)
                }
                BatteryRow(palette, device.ignoringBattery, device.xiaomi) { onOpen(ConnectionSetting.FingertipBattery) }
                if (device.xiaomi) {
                    AutostartRow(palette, app, onOpen)
                    CheckRow(palette, stringResource(R.string.connection_windows), null,
                        hint = stringResource(R.string.connection_windows_hint), action = R.string.connection_manual,
                    ) { onOpen(ConnectionSetting.BackgroundWindows) }
                }
            }
            ActionButton(palette, { explain = true }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.connection_why), modifier = Modifier.weight(1f), fontSize = 15.sp)
                Text("›", fontSize = 20.sp)
            }
            if (explain) {
                Dialog(onDismissRequest = { explain = false }) {
                    Column(
                        Modifier.background(palette.ground, RoundedCornerShape(28.dp)).fadingVerticalScroll().padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(stringResource(R.string.connection_why), color = palette.text, fontSize = 19.sp, fontWeight = FontWeight.Medium)
                        Text(
                            stringResource(if (device.xiaomi) R.string.connection_why_xiaomi else R.string.connection_why_android),
                            color = palette.text, fontSize = 15.sp, lineHeight = 23.sp,
                        )
                        ActionButton(palette, stringResource(R.string.close), { explain = false }, wide = true)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SectionTitle(title: String, palette: Palette) {
    Text(title, color = palette.text, fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(vertical = 10.dp))
    HorizontalDivider(color = palette.text.copy(alpha = 0.15f))
}

@Composable
private fun AutostartRow(palette: Palette, app: String, onOpen: (ConnectionSetting) -> Unit) {
    CheckRow(palette, stringResource(R.string.connection_autostart), null,
        hint = stringResource(R.string.connection_autostart_hint, app), action = R.string.connection_manual,
    ) { onOpen(ConnectionSetting.Autostart) }
}

@Composable
private fun BatteryRow(palette: Palette, unrestricted: Boolean, xiaomi: Boolean, onClick: () -> Unit) {
    CheckRow(
        palette, stringResource(R.string.connection_battery), unrestricted,
        hint = when {
            unrestricted -> null
            xiaomi -> stringResource(R.string.connection_battery_xiaomi)
            else -> stringResource(R.string.connection_battery_android)
        },
        action = if (unrestricted) R.string.connection_check else R.string.connection_settings,
        showAction = !unrestricted || xiaomi,
        onClick = onClick,
    )
}

@Composable
private fun CheckRow(
    palette: Palette,
    label: String,
    ready: Boolean?,
    hint: String? = null,
    action: Int = R.string.connection_settings,
    showAction: Boolean = ready != true,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val mark = Modifier.size(21.dp)
        when (ready) {
            true -> {
                val done = stringResource(R.string.connection_enabled)
                Box(mark.background(Color(0xFF96F1CC), CircleShape).semantics { contentDescription = done }, contentAlignment = Alignment.Center) {
                    Text("✓", color = Color(0xFF063A30), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
            false -> Icon(painterResource(R.drawable.ic_activity_problem), stringResource(R.string.connection_needed), mark, Color(0xFFFFD78C))
            null -> Icon(painterResource(R.drawable.ic_settings), null, mark, palette.muted)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, top = 7.dp, bottom = 7.dp)) {
            Text(label, color = palette.text, fontSize = 15.sp, lineHeight = 21.sp)
            if (hint != null) Text(hint, color = palette.muted, fontSize = 13.sp, lineHeight = 19.sp)
        }
        if (showAction) ActionButton(palette, stringResource(action), onClick)
    }
}
