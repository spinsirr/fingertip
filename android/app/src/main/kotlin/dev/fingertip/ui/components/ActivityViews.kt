package dev.fingertip.ui.components

import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.fingertip.R
import dev.fingertip.data.ActionKind
import dev.fingertip.data.Problem
import dev.fingertip.ui.ActivityItem
import dev.fingertip.ui.ActivityUiState
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The red of [AttentionColors], for failed and blocked actions on any state's colors. */
val ProblemTint = AttentionColors.shapeB

@Composable
fun ActivityCard(
    haze: HazeState,
    palette: Palette,
    activity: ActivityUiState,
    onSeeAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val now = rememberNow()
    GlassCard(haze, palette, modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.activity_title), color = palette.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (!activity.isEmpty) {
                ActionButton(palette, stringResource(R.string.activity_see_all), onSeeAll)
            }
        }
        if (activity.isEmpty) {
            Text(stringResource(R.string.no_actions), color = palette.text, fontSize = 15.sp, modifier = Modifier.padding(vertical = 8.dp))
        }
        Column(Modifier.weight(1f, fill = false).fadingVerticalScroll()) {
            activity.recent.forEachIndexed { index, group ->
                if (index > 0) {
                    HorizontalDivider(Modifier.padding(top = 10.dp), color = Color.White.copy(alpha = 0.16f))
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).padding(end = 12.dp)) { AppChip(palette, group.app) }
                    Text(ago(now - group.atMillis), color = palette.muted, fontSize = 13.sp)
                }
                group.items.forEach { item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        ActivityIcon(palette, item.problem?.let(::problemIcon) ?: kindIcon(item.kind), item.problem != null)
                        Spacer(Modifier.width(12.dp))
                        ItemText(palette, item, Modifier.weight(1f))
                        Spacer(Modifier.width(12.dp))
                        Text(ago(now - item.atMillis), color = palette.muted, fontSize = 13.sp)
                    }
                }
                group.reads?.let { reads ->
                    ReadCountRow(palette, R.drawable.ic_activity_read, R.string.activity_screen_reads, reads.screens)
                    ReadCountRow(palette, R.drawable.ic_activity_camera, R.string.activity_screenshots, reads.screenshots)
                    ReadCountRow(palette, R.drawable.ic_activity_read, R.string.activity_app_lists, reads.appLists)
                }
            }
        }
    }
}

@Composable
fun AppChip(palette: Palette, label: String) {
    Box(
        Modifier.height(22.dp).background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(11.dp)).padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = palette.text, fontSize = 12.sp, maxLines = 1) }
}

/** The title of [item], and for a problem the reason under it. Reads that worked are muted. */
@Composable
fun ItemText(palette: Palette, item: ActivityItem, modifier: Modifier = Modifier) {
    Column(modifier) {
        if (item.problem == null) {
            Text(item.description, color = if (item.isRead) palette.muted else palette.text, fontSize = 15.sp, lineHeight = 20.sp)
        } else {
            Text(problemTitle(item.kind, item.problem, item.attempts), color = palette.text, fontSize = 15.sp, lineHeight = 20.sp)
            Text(problemReason(item), color = palette.muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun ActivityIcon(palette: Palette, @DrawableRes icon: Int, problem: Boolean = false) {
    Box(
        Modifier.size(30.dp).background(
            if (problem) ProblemTint.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.12f),
            RoundedCornerShape(10.dp),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = if (problem) AttentionColors.text else palette.text,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun ReadCountRow(palette: Palette, @DrawableRes icon: Int, @StringRes label: Int, count: Int) {
    if (count <= 0) return
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        ActivityIcon(palette, icon)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(label), color = palette.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(count.toString(), color = palette.muted, fontSize = 15.sp)
    }
}

@DrawableRes
private fun kindIcon(kind: ActionKind): Int = when (kind) {
    ActionKind.Tap -> R.drawable.ic_activity_tap
    ActionKind.Swipe -> R.drawable.ic_activity_swipe
    ActionKind.Scroll -> R.drawable.ic_activity_scroll
    ActionKind.Type -> R.drawable.ic_activity_type
    ActionKind.Key -> R.drawable.ic_activity_key
    ActionKind.Launch -> R.drawable.ic_activity_open
    ActionKind.ReadScreen, ActionKind.Screenshot, ActionKind.ListApps -> R.drawable.ic_activity_read
    ActionKind.Other -> R.drawable.ic_activity_other
}

@DrawableRes
fun problemIcon(problem: Problem): Int = when (problem) {
    Problem.KeptOut -> R.drawable.ic_activity_blocked
    Problem.Blocked, Problem.Failed -> R.drawable.ic_activity_problem
}

@StringRes
private fun kindNoun(kind: ActionKind): Int = when (kind) {
    ActionKind.Tap -> R.string.activity_kind_tap
    ActionKind.Swipe -> R.string.activity_kind_swipe
    ActionKind.Scroll -> R.string.activity_kind_scroll
    ActionKind.Type -> R.string.activity_kind_type
    ActionKind.Key -> R.string.activity_kind_key
    ActionKind.Launch -> R.string.activity_kind_launch
    ActionKind.ReadScreen -> R.string.activity_kind_read_screen
    ActionKind.Screenshot -> R.string.activity_kind_screenshot
    ActionKind.ListApps -> R.string.activity_kind_list_apps
    ActionKind.Other -> R.string.activity_kind_other
}

@Composable
private fun problemTitle(kind: ActionKind, problem: Problem, attempts: Int): String = when (problem) {
    Problem.Blocked -> stringResource(R.string.activity_blocked, stringResource(kindNoun(kind)))
    Problem.Failed -> stringResource(R.string.activity_failed, stringResource(kindNoun(kind)))
    Problem.KeptOut -> if (attempts > 1) {
        stringResource(R.string.activity_blocked_attempts, attempts)
    } else {
        stringResource(R.string.activity_kept_out)
    }
}

@Composable
private fun problemReason(item: ActivityItem): String = when (item.problem) {
    Problem.Blocked -> stringResource(R.string.activity_reason_paused)
    Problem.KeptOut -> stringResource(
        R.string.activity_reason_blocked_app,
        checkNotNull(item.reason) { "a kept-out action must name the blocked app" },
    )
    Problem.Failed, null -> checkNotNull(item.reason) { "a failed action must have a reason" }.replaceFirstChar { it.uppercase() }
}

/** The time now, once a second, for relative times. */
@Composable
fun rememberNow(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1000)
            value = System.currentTimeMillis()
        }
    }
    return now
}

@Composable
fun ago(millis: Long): String {
    val seconds = maxOf(0L, millis / 1000)
    return when {
        seconds < 3 -> stringResource(R.string.time_now)
        seconds < 60 -> stringResource(R.string.time_seconds, seconds.toInt())
        seconds < 3600 -> stringResource(R.string.time_minutes, (seconds / 60).toInt())
        seconds < 86_400 -> stringResource(R.string.time_hours, (seconds / 3600).toInt())
        else -> stringResource(R.string.activity_time_days, (seconds / 86_400).toInt())
    }
}

/** The clock time in the user's 12- or 24-hour format. */
@Composable
fun clockTime(atMillis: Long): String = DateUtils.formatDateTime(LocalContext.current, atMillis, DateUtils.FORMAT_SHOW_TIME)

/** The clock time, with "Yesterday" or the date when it is not today. */
@Composable
fun dayTime(atMillis: Long): String {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(atMillis).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when (day) {
        today -> clockTime(atMillis)
        today.minusDays(1) -> stringResource(R.string.activity_yesterday, clockTime(atMillis))
        else -> DateUtils.formatDateTime(
            LocalContext.current, atMillis,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR or DateUtils.FORMAT_SHOW_TIME,
        )
    }
}
