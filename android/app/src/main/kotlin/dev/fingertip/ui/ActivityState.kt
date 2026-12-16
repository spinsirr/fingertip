package dev.fingertip.ui

import dev.fingertip.data.Action
import dev.fingertip.data.ActionKind
import dev.fingertip.data.ActivityRepository
import dev.fingertip.data.Problem
import java.util.concurrent.TimeUnit

enum class ActivityFilter { All, Recent, Changes, ScreenViews, Problems }

data class ActivityItem(
    val id: Long,
    val kind: ActionKind,
    val description: String,
    val atMillis: Long,
    val problem: Problem?,
    val reason: String?,
    val attempts: Int = 1,
) {
    val isRead: Boolean get() = kind.isRead && problem == null
}

data class ReadCount(val screens: Int, val screenshots: Int, val appLists: Int)

/** Consecutive actions in one app on the home card, newest first. Reads that worked are only counted. */
data class AppGroup(val app: String, val atMillis: Long, val items: List<ActivityItem>, val reads: ReadCount?)

/** Consecutive actions in one app inside a session, oldest first. */
data class AppRun(val app: String, val items: List<ActivityItem>)

/** Actions of one agent with gaps under [ActivityGrouping.SESSION_GAP_MS]. The counts cover the whole session, not only the filter. */
data class Session(
    val id: Long,
    val agent: String,
    val startMillis: Long,
    val endMillis: Long,
    val count: Int,
    val apps: List<String>,
    val problems: Int,
    val runs: List<AppRun>,
)

data class ActivityUiState(
    val recent: List<AppGroup>,
    val sessions: List<Session>,
    val filter: ActivityFilter,
    val isEmpty: Boolean,
) {
    companion object {
        val Empty = ActivityUiState(emptyList(), emptyList(), ActivityFilter.All, true)
    }
}

object ActivityGrouping {
    val SESSION_GAP_MS = TimeUnit.MINUTES.toMillis(10)
    const val RECENT_ACTIONS = 10

    /** Names for the MCP client names of known agents. Null when the computer sent no name. */
    fun agentName(client: String?): String? = when {
        client.isNullOrBlank() -> null
        client.startsWith("claude-code") -> "Claude Code"
        client.startsWith("codex") -> "Codex"
        client.startsWith("cursor") -> "Cursor"
        else -> client
    }

    /** [actions] are newest first, as the repository gives them. */
    fun build(
        actions: List<Action>,
        filter: ActivityFilter,
        appLabel: (String?) -> String,
        agentLabel: (String?) -> String,
    ): ActivityUiState = ActivityUiState(
        recent = recent(actions, appLabel),
        sessions = sessions(actions, filter, appLabel, agentLabel),
        filter = filter,
        isEmpty = actions.isEmpty(),
    )

    fun recent(newestFirst: List<Action>, appLabel: (String?) -> String): List<AppGroup> =
        runsByApp(recentItems(newestFirst)) { (app) -> app }.map { run ->
            val (app, latest) = run.first()
            val items = run.map { (_, item) -> item }
            val reads = items.filter { it.isRead }
            AppGroup(
                app = appLabel(app),
                atMillis = latest.atMillis,
                items = items.filterNot { it.isRead },
                reads = if (reads.isEmpty()) null else ReadCount(
                    screens = reads.count { it.kind == ActionKind.ReadScreen },
                    screenshots = reads.count { it.kind == ActionKind.Screenshot },
                    appLists = reads.count { it.kind == ActionKind.ListApps },
                ),
            )
        }

    private fun recentItems(newestFirst: List<Action>): List<Pair<String?, ActivityItem>> = buildList {
        var index = 0
        while (index < newestFirst.size && size < RECENT_ACTIONS) {
            val latest = newestFirst[index++]
            var attempts = 1
            while (index < newestFirst.size && repeatsBlockedAttempt(latest, newestFirst[index])) {
                index++
                attempts++
            }
            add(latest.app to item(latest, attempts))
        }
    }

    private fun repeatsBlockedAttempt(latest: Action, older: Action): Boolean =
        latest.problem == Problem.KeptOut && older.problem == Problem.KeptOut &&
            !latest.agent.isNullOrBlank() && latest.agent == older.agent &&
            latest.app == older.app && latest.reason == older.reason &&
            latest.atMillis - older.atMillis < ActivityRepository.WORKING_MS

    /** Sessions newest first. A session with no action that passes [filter] is left out. */
    fun sessions(
        newestFirst: List<Action>,
        filter: ActivityFilter,
        appLabel: (String?) -> String,
        agentLabel: (String?) -> String,
    ): List<Session> = newestFirst
        .groupBy { it.agent }
        .flatMap { (agent, ofAgent) -> splitAtGaps(ofAgent.asReversed()).map { agent to it } }
        .sortedByDescending { (_, actions) -> actions.last().atMillis }
        .mapNotNull { (agent, oldestFirst) ->
            val shown = oldestFirst.filter { passes(it, filter) }
            if (shown.isEmpty()) return@mapNotNull null
            Session(
                id = oldestFirst.first().id,
                agent = agentLabel(agent),
                startMillis = oldestFirst.first().atMillis,
                endMillis = oldestFirst.last().atMillis,
                count = oldestFirst.size,
                apps = oldestFirst.map { appLabel(it.app) }.distinct(),
                problems = oldestFirst.count { it.problem != null },
                runs = runsByApp(shown, Action::app).map { run ->
                    AppRun(appLabel(run.first().app), run.map { item(it) })
                },
            )
        }

    fun passes(action: Action, filter: ActivityFilter): Boolean = when (filter) {
        ActivityFilter.All, ActivityFilter.Recent -> true
        ActivityFilter.Changes -> !action.kind.isRead
        ActivityFilter.ScreenViews -> action.kind.isRead
        ActivityFilter.Problems -> action.problem != null
    }

    private fun splitAtGaps(oldestFirst: List<Action>): List<List<Action>> {
        val sessions = mutableListOf<MutableList<Action>>()
        for (action in oldestFirst) {
            val last = sessions.lastOrNull()?.last()
            if (last == null || action.atMillis - last.atMillis >= SESSION_GAP_MS) sessions.add(mutableListOf())
            sessions.last().add(action)
        }
        return sessions
    }

    private fun <T> runsByApp(actions: List<T>, app: (T) -> String?): List<List<T>> {
        val runs = mutableListOf<MutableList<T>>()
        for (action in actions) {
            if (runs.isEmpty() || app(runs.last().last()) != app(action)) runs.add(mutableListOf())
            runs.last().add(action)
        }
        return runs
    }

    private fun item(action: Action, attempts: Int = 1) =
        ActivityItem(action.id, action.kind, action.description, action.atMillis, action.problem, action.reason, attempts)
}
