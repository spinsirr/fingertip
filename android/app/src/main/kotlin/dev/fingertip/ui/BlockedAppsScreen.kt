package dev.fingertip.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.chrisbanes.haze.HazeState
import dev.fingertip.R
import dev.fingertip.ui.components.ActionButton
import dev.fingertip.ui.components.Palette
import dev.fingertip.ui.components.fadingEdges
import dev.fingertip.ui.components.glass

@Composable
fun BlockedAppsScreen(
    haze: HazeState,
    palette: Palette,
    onClose: (() -> Unit)? = null,
    viewModel: BlockedAppsViewModel = viewModel(),
) {
    if (onClose != null) BackHandler(onBack = onClose)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.reload() }
    }
    val choices by viewModel.choices.collectAsState()
    val state by viewModel.uiState.collectAsState()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onClose == null) {
                Text(
                    stringResource(R.string.menu_blocked_apps),
                    color = palette.text, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            } else {
                val back = stringResource(R.string.blocked_back_description)
                ActionButton(palette, onClose, Modifier.semantics { contentDescription = back }) {
                    Text(stringResource(R.string.blocked_back), fontSize = 17.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        Text(
            stringResource(R.string.blocked_intro),
            color = palette.muted, fontSize = 14.sp, lineHeight = 20.sp,
            modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 12.dp),
        )
        if (state.loaded) {
            val list = rememberLazyListState()
            val blocked = stringResource(R.string.blocked_section_blocked)
            val others = stringResource(R.string.blocked_section_other)
            LazyColumn(
                Modifier.fillMaxWidth().glass(haze, palette.ground).fadingEdges(list),
                state = list,
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 8.dp),
            ) {
                item {
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(choices.lockNotifications, role = Role.Switch, onValueChange = viewModel::setLockNotifications)
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(stringResource(R.string.lock_notifications), color = palette.text, fontSize = 15.sp)
                            Text(stringResource(R.string.lock_notifications_detail), color = palette.muted, fontSize = 13.sp)
                        }
                        Switch(checked = choices.lockNotifications, onCheckedChange = null)
                    }
                }
                section(palette, others, state.others, viewModel::setBlocked)
                section(palette, blocked, state.blocked, viewModel::setBlocked)
                item {
                    Text(
                        stringResource(R.string.blocked_footer),
                        color = palette.muted, fontSize = 13.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    )
                }
            }
        }
    }
}

private fun LazyListScope.section(palette: Palette, title: String, rows: List<BlockedAppRow>, onBlocked: (String, Boolean) -> Unit) {
    if (rows.isEmpty()) return
    item {
        Text(title, color = palette.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
    }
    items(rows, key = { it.packageName }) { row ->
        Row(
            Modifier.fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .toggleable(!row.blocked, enabled = !row.protected, role = Role.Switch) { onBlocked(row.packageName, !it) }
                .padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(row.icon, contentDescription = null, modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(12.dp))
            Text(
                row.label,
                color = palette.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = !row.blocked,
                enabled = !row.protected,
                onCheckedChange = null, // The whole row toggles, so the label is part of the touch target.
                colors = SwitchDefaults.colors(
                    checkedThumbColor = palette.ground,
                    checkedTrackColor = palette.text,
                    checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = palette.text,
                    uncheckedTrackColor = Color.White.copy(alpha = 0.2f),
                    uncheckedBorderColor = Color.Transparent,
                ),
            )
        }
    }
}
