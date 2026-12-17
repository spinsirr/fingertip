package dev.fingertip.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.chrisbanes.haze.HazeState
import dev.fingertip.R
import dev.fingertip.data.Tailnet
import dev.fingertip.mcp.DirectMcp
import dev.fingertip.ui.components.ActionButton
import dev.fingertip.ui.components.GlassCard
import dev.fingertip.ui.components.Palette

@Composable
internal fun DirectMcpCard(haze: HazeState, palette: Palette, running: Boolean) {
    val active by DirectMcp.active.collectAsState()
    val waiting by DirectMcp.reconnecting.collectAsState()
    val failed by DirectMcp.failed.collectAsState()
    var open by remember(active) { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    val session = active
    GlassCard(haze, palette) {
        Text(stringResource(R.string.direct_title), color = palette.text, fontSize = 17.sp)
        val status = when {
            !running -> stringResource(R.string.direct_need_service)
            waiting -> stringResource(R.string.paired_waiting)
            failed -> stringResource(R.string.direct_failure)
            session == null -> stringResource(R.string.direct_intro)
            session.auth != null -> stringResource(R.string.paired_on)
            else -> stringResource(R.string.direct_on, session.peer)
        }
        Text(status, color = palette.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(vertical = 6.dp))
        PairedDevices(palette, session, running, waiting)
        if (!waiting && session?.auth == null) {
            ActionButton(palette, stringResource(if (session == null) R.string.direct_setup else R.string.direct_show),
                onClick = { open = true }, enabled = running, wide = true)
        }
        if (waiting || session != null) {
            val label = if (waiting || session?.auth != null) R.string.paired_stop else R.string.direct_stop
            ActionButton(palette, stringResource(label), DirectMcp::stop, wide = true)
        }
    }
    if (open && running) {
        val shape = RoundedCornerShape(28.dp)
        val buttons = ButtonDefaults.textButtonColors(contentColor = palette.text, disabledContentColor = palette.muted.copy(alpha = 0.5f))
        AlertDialog(
            modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), shape),
            shape = shape,
            containerColor = palette.ground,
            titleContentColor = palette.text,
            textContentColor = palette.muted,
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.direct_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (session == null) {
                        Text(stringResource(R.string.direct_consent))
                        OutlinedTextField(
                            value = address, onValueChange = { address = it.trim() }, singleLine = true,
                            label = { Text(stringResource(R.string.direct_peer)) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = palette.text, unfocusedTextColor = palette.text,
                                focusedLabelColor = palette.text, unfocusedLabelColor = palette.muted,
                                focusedBorderColor = palette.text, unfocusedBorderColor = palette.muted,
                                cursorColor = palette.text,
                            ),
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    } else {
                        Text(stringResource(R.string.direct_help))
                        Text(session.url, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(vertical = 12.dp))
                        Text(session.token.orEmpty(), fontFamily = FontFamily.Monospace)
                    }
                }
            },
            confirmButton = {
                if (session == null) {
                    TextButton(colors = buttons, onClick = { DirectMcp.start(address); open = false }, enabled = Tailnet.isTailAddress(address)) {
                        Text(stringResource(R.string.direct_start))
                    }
                } else TextButton(colors = buttons, onClick = { open = false }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                if (session == null) TextButton(colors = buttons, onClick = { open = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}
