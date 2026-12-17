package dev.fingertip.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.fingertip.R
import dev.fingertip.mcp.DirectMcp
import dev.fingertip.mcp.TrustedComputers
import dev.fingertip.ui.components.ActionButton
import dev.fingertip.ui.components.GlassBackdrop
import dev.fingertip.ui.components.Palette
import dev.fingertip.ui.components.fadingVerticalScroll
import dev.fingertip.ui.components.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PairingDialog(colors: Palette) {
    val active by DirectMcp.active.collectAsState()
    val server = active ?: return
    val auth = server.auth ?: return
    val pairing by auth.window.collectAsState()
    val window = pairing ?: return
    var seconds by remember(window) { mutableIntStateOf(120) }
    LaunchedEffect(window) {
        while (true) {
            seconds = ((window.expires - SystemClock.elapsedRealtime() + 999) / 1000).toInt()
            if (seconds <= 0) {
                auth.close()
                break
            }
            delay(500)
        }
    }
    val remaining by window.remaining.collectAsState()
    var showAddress by remember(window) { mutableStateOf(false) }
    // A separate secure window keeps the code out of system screenshots and recents.
    Dialog(
        onDismissRequest = auth::close,
        properties = DialogProperties(
            securePolicy = SecureFlagPolicy.SecureOn, usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        ),
    ) {
        GlassBackdrop(colors) { haze, palette ->
            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.app_name), color = palette.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    ActionButton(palette, stringResource(android.R.string.cancel), auth::close)
                }
                Column(
                    Modifier.weight(1f).widthIn(max = 440.dp).fillMaxWidth().padding(top = 14.dp, bottom = 24.dp)
                        .glass(haze, palette.ground).fadingVerticalScroll().padding(horizontal = 22.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.size(84.dp).background(Color.White.copy(alpha = 0.05f), CircleShape),
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.size(66.dp).background(Color.White.copy(alpha = 0.11f), CircleShape)
                            .border(1.dp, Color.White.copy(alpha = 0.32f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_computer), null, Modifier.size(32.dp), tint = palette.text)
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text(stringResource(R.string.pair_title), color = palette.text, fontSize = 28.sp,
                        lineHeight = 34.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    val command = "fingertip pair"
                    val instructions = stringResource(R.string.pair_instructions, command)
                    Text(buildAnnotatedString {
                        append(instructions)
                        val start = instructions.indexOf(command)
                        if (start >= 0) addStyle(SpanStyle(color = palette.text, fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium), start, start + command.length)
                    }, color = palette.muted, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(32.dp))
                    PairCode(window.code, seconds.coerceIn(0, 120), remaining, palette)
                    Spacer(Modifier.height(28.dp))
                    Text(stringResource(R.string.pair_warning), color = palette.muted, textAlign = TextAlign.Center,
                        fontSize = 14.sp, lineHeight = 21.sp)
                    Spacer(Modifier.height(12.dp))
                    ActionButton(palette, stringResource(if (showAddress) R.string.pair_hide else R.string.pair_show),
                        { showAddress = !showAddress }, wide = true)
                    if (showAddress) {
                        Text(server.url, fontFamily = FontFamily.Monospace, color = palette.text,
                            fontSize = 14.sp, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun PairCode(code: String, seconds: Int, remaining: Int, palette: Palette) {
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        // Keep both groups together on narrow devices and with large system fonts.
        val size = with(LocalDensity.current) { (maxWidth / 5.6f).toSp() }
        Text(code.chunked(3).joinToString(" "), fontWeight = FontWeight.Medium, color = palette.text,
            fontSize = size.value.coerceAtMost(52f).sp, letterSpacing = 0.07.em, maxLines = 1)
    }
    Spacer(Modifier.height(14.dp))
    Box(Modifier.widthIn(max = 232.dp).fillMaxWidth().height(4.dp).clip(CircleShape)
        .background(Color.White.copy(alpha = 0.14f))) {
        Box(Modifier.fillMaxWidth(seconds / 120f).fillMaxHeight().background(palette.text, CircleShape))
    }
    Spacer(Modifier.height(10.dp))
    val attempts = pluralStringResource(R.plurals.pair_attempts, remaining, remaining)
    Text(stringResource(R.string.pair_timeout, seconds / 60, seconds % 60, attempts),
        color = palette.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
}

@Composable
internal fun PairedDevices(palette: Palette, session: DirectMcp.Active?, running: Boolean, waiting: Boolean) {
    val devices by TrustedComputers.devices.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf(false) }
    val auth = session?.auth
    if (!waiting && session == null && devices.isNotEmpty()) {
        ActionButton(palette, stringResource(R.string.paired_start), { DirectMcp.start() }, enabled = running, wide = true)
    }
    if (!waiting && (session == null || auth != null)) {
        ActionButton(palette, stringResource(R.string.pair_title), {
            if (auth == null) DirectMcp.start(pair = true) else auth.open()
        }, enabled = running, wide = true, icon = R.drawable.ic_computer,
            modifier = Modifier.background(Color.White.copy(alpha = 0.12f), CircleShape))
    }
    for (device in devices) {
        Text(device.name + " · " + device.ip, color = palette.text, fontSize = 15.sp,
            modifier = Modifier.padding(top = 8.dp))
        ActionButton(palette, stringResource(R.string.paired_forget), {
            scope.launch {
                error = withContext(Dispatchers.IO) { runCatching { TrustedComputers.revoke(device) }.isFailure }
            }
        })
    }
    if (error) Text(stringResource(R.string.revoke_failed), color = palette.text)
}
