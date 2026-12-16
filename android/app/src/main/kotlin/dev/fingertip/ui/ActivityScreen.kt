package dev.fingertip.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.fingertip.R
import dev.fingertip.data.ActivityRepository
import dev.fingertip.ui.components.ActionButton
import dev.fingertip.ui.components.ActivityCard
import dev.fingertip.ui.components.AppChip
import dev.fingertip.ui.components.ConfirmationDialog
import dev.fingertip.ui.components.GlassText
import dev.fingertip.ui.components.ItemText
import dev.fingertip.ui.components.Palette
import dev.fingertip.ui.components.ProblemTint
import dev.fingertip.ui.components.clockTime
import dev.fingertip.ui.components.dayTime
import dev.fingertip.ui.components.fadingEdges
import dev.fingertip.ui.components.glass
import dev.fingertip.ui.components.problemIcon
import dev.fingertip.ui.components.rememberNow

@Composable
fun ActivityScreen(
    haze: HazeState,
    palette: Palette,
    activity: ActivityUiState,
    onFilter: (ActivityFilter) -> Unit,
    onClear: () -> Unit,
) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    // The newest session is open; a tap opens or closes any session. Ids are saved as an array so rotation keeps them.
    var toggled by rememberSaveable { mutableStateOf(longArrayOf()) }

    val margin = 16.dp
    val inset = Modifier.padding(horizontal = margin)
    Column(Modifier.fillMaxSize()) {
        Row(inset.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.open_activity),
                color = palette.text, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 8.dp).weight(1f).semantics { heading() },
            )
            if (!activity.isEmpty) {
                ActionButton(palette, stringResource(R.string.activity_clear), { confirmClear = true })
            }
        }
        val tabs = rememberScrollState()
        PrimaryScrollableTabRow(
            selectedTabIndex = activity.filter.ordinal,
            scrollState = tabs,
            containerColor = Color.Transparent,
            indicator = {},
            divider = {},
            minTabWidth = 0.dp,
            edgePadding = margin - 4.dp,
            modifier = Modifier.fadingEdges(tabs, Orientation.Horizontal),
        ) {
            ActivityFilter.entries.forEach { filter ->
                FilterChip(palette, filterLabel(filter), selected = filter == activity.filter) { onFilter(filter) }
            }
        }
        if (activity.filter == ActivityFilter.Recent) {
            ActivityCard(haze, palette, activity, onSeeAll = { onFilter(ActivityFilter.All) }, modifier = inset)
        } else {
            val list = rememberLazyListState()
            LazyColumn(
                inset.weight(1f).fadingEdges(list),
                state = list,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (activity.sessions.isEmpty()) {
                    item {
                        GlassText(
                            haze, palette,
                            stringResource(if (activity.isEmpty) R.string.no_actions else R.string.activity_filter_empty),
                        )
                    }
                }
                items(activity.sessions, key = { it.id }) { session ->
                    val newest = session.id == activity.sessions.first().id
                    val open = newest != (session.id in toggled)
                    SessionCard(haze, palette, session, open) {
                        toggled = if (session.id in toggled) toggled.filter { it != session.id }.toLongArray() else toggled + session.id
                    }
                }
                item {
                    Text(
                        stringResource(R.string.activity_kept),
                        color = palette.muted, fontSize = 13.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                    )
                }
            }
        }
    }
    if (confirmClear) {
        ConfirmationDialog(
            palette,
            title = stringResource(R.string.activity_clear_title),
            message = stringResource(R.string.activity_clear_text),
            confirmLabel = stringResource(R.string.activity_clear),
            onConfirm = {
                confirmClear = false
                onClear()
            },
            onCancel = { confirmClear = false },
        )
    }
}

@Composable
private fun FilterChip(palette: Palette, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.padding(horizontal = 4.dp).heightIn(min = 48.dp).wrapContentHeight()
            .minimumInteractiveComponentSize()
            .heightIn(min = 30.dp)
            .clip(CircleShape)
            .background(if (selected) palette.text else Color.White.copy(alpha = 0.14f))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) palette.ground else palette.text, fontSize = 13.sp)
    }
}

@Composable
private fun filterLabel(filter: ActivityFilter): String = stringResource(
    when (filter) {
        ActivityFilter.All -> R.string.activity_filter_all
        ActivityFilter.Recent -> R.string.activity_filter_recent
        ActivityFilter.Changes -> R.string.activity_filter_changes
        ActivityFilter.ScreenViews -> R.string.activity_filter_screen_views
        ActivityFilter.Problems -> R.string.activity_filter_problems
    },
)

@Composable
private fun SessionCard(haze: HazeState, palette: Palette, session: Session, open: Boolean, onToggle: () -> Unit) {
    val now = rememberNow()
    Column(
        Modifier.fillMaxWidth().glass(haze, palette.ground).clickable(onClick = onToggle).padding(horizontal = 18.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(session.agent, color = palette.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(timeRange(session, now), color = palette.muted, fontSize = 13.sp)
        }
        Text(
            buildList {
                add(pluralStringResource(R.plurals.activity_actions, session.count, session.count))
                add(session.apps.joinToString(", "))
                if (session.problems > 0) add(pluralStringResource(R.plurals.activity_problems, session.problems, session.problems))
            }.joinToString(stringResource(R.string.activity_separator)),
            color = palette.muted, fontSize = 13.sp,
            modifier = Modifier.padding(bottom = if (open) 6.dp else 0.dp),
        )
        if (open) Timeline(palette, session)
    }
}

@Composable
private fun Timeline(palette: Palette, session: Session) {
    Column {
        session.runs.forEach { run ->
            Box(Modifier.padding(top = 8.dp, bottom = 2.dp)) { AppChip(palette, run.app) }
            run.items.forEach { item ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (item.problem != null) {
                        Icon(
                            painterResource(problemIcon(item.problem)), contentDescription = null,
                            tint = ProblemTint, modifier = Modifier.padding(end = 8.dp).size(16.dp),
                        )
                    }
                    ItemText(palette, item, Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    Text(clockTime(item.atMillis), color = palette.muted, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun timeRange(session: Session, now: Long): String {
    val start = dayTime(session.startMillis)
    val ongoing = now - session.endMillis < ActivityRepository.WORKING_MS
    val sameMinute = session.endMillis / 60_000 == session.startMillis / 60_000
    return when {
        ongoing -> stringResource(R.string.activity_time_range, start, stringResource(R.string.time_now))
        sameMinute -> start
        else -> stringResource(R.string.activity_time_range, start, clockTime(session.endMillis))
    }
}
