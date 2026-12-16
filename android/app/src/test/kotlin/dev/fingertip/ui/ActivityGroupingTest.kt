package dev.fingertip.ui

import dev.fingertip.data.Action
import dev.fingertip.data.ActionKind
import dev.fingertip.data.ActivityRepository
import dev.fingertip.data.Problem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityGroupingTest {
    private var nextId = 0L
    private val label = { app: String? -> app ?: "?" }
    private val agent = { client: String? -> ActivityGrouping.agentName(client) ?: "Agent" }

    private fun action(
        minute: Int,
        kind: ActionKind,
        app: String? = "Settings",
        client: String? = "claude-code",
        problem: Problem? = null,
    ) = Action(
        id = ++nextId, atMillis = minute * MINUTE, kind = kind, description = "$kind at $minute",
        problem = problem, reason = if (problem == Problem.Failed) "it failed" else null, agent = client, app = app,
    )

    private fun newestFirst(vararg actions: Action) = actions.sortedByDescending { it.atMillis }

    @Test
    fun homeGroupsConsecutiveActionsByAppAndFoldsReads() {
        val actions = newestFirst(
            action(1, ActionKind.Launch, app = "Edge", problem = Problem.Blocked),
            action(2, ActionKind.ReadScreen),
            action(3, ActionKind.Type),
            action(4, ActionKind.ReadScreen),
            action(5, ActionKind.Screenshot, problem = Problem.Failed),
            action(6, ActionKind.Screenshot),
            action(7, ActionKind.Tap),
        )
        val groups = ActivityGrouping.recent(actions, label)

        assertEquals(listOf("Settings", "Edge"), groups.map { it.app })
        val settings = groups[0]
        assertEquals(7 * MINUTE, settings.atMillis)
        // A failed read is a problem, so it stays a row; reads that worked are only counted.
        assertEquals(listOf(ActionKind.Tap, ActionKind.Screenshot, ActionKind.Type), settings.items.map { it.kind })
        assertEquals(ReadCount(screens = 2, screenshots = 1, appLists = 0), settings.reads)
        assertEquals(Problem.Blocked, groups[1].items.single().problem)
        assertNull(groups[1].reads)
    }

    @Test
    fun anAppVisitedTwiceGivesTwoGroups() {
        val actions = newestFirst(
            action(1, ActionKind.Tap, app = "Settings"),
            action(2, ActionKind.Tap, app = "Edge"),
            action(3, ActionKind.Tap, app = "Settings"),
        )
        assertEquals(listOf("Settings", "Edge", "Settings"), ActivityGrouping.recent(actions, label).map { it.app })
    }

    @Test
    fun sessionsSplitByAgentAndAtTenMinuteGaps() {
        val actions = newestFirst(
            action(0, ActionKind.Launch),
            action(9, ActionKind.Tap),
            action(12, ActionKind.Tap, client = "codex-mcp-client", app = "Clock", problem = Problem.Failed),
            // 10 minutes after the last Claude Code action: a new session.
            action(19, ActionKind.Tap, app = "Edge"),
            action(20, ActionKind.ReadScreen, app = "Edge"),
        )
        val sessions = ActivityGrouping.sessions(actions, ActivityFilter.All, label, agent)

        assertEquals(listOf("Claude Code", "Codex", "Claude Code"), sessions.map { it.agent })
        val (latest, codex, first) = sessions
        assertEquals(19 * MINUTE to 20 * MINUTE, latest.startMillis to latest.endMillis)
        assertEquals(2, first.count)
        assertEquals(listOf("Settings"), first.apps)
        assertEquals(1, codex.problems)
        assertEquals(0, latest.problems)
        // The timeline runs oldest first.
        assertEquals(listOf(ActionKind.Tap, ActionKind.ReadScreen), latest.runs.single().items.map { it.kind })
    }

    @Test
    fun aSessionTimelineStartsANewRunWhenTheAppChanges() {
        val actions = newestFirst(
            action(0, ActionKind.Launch, app = "Settings"),
            action(1, ActionKind.Tap, app = "Settings"),
            action(2, ActionKind.Launch, app = "Edge"),
        )
        val session = ActivityGrouping.sessions(actions, ActivityFilter.All, label, agent).single()
        assertEquals(listOf("Settings" to 2, "Edge" to 1), session.runs.map { it.app to it.items.size })
        assertEquals(listOf("Settings", "Edge"), session.apps)
    }

    @Test
    fun filtersPickRowsButKeepTheSessionCounts() {
        val actions = newestFirst(
            action(0, ActionKind.Tap),
            action(1, ActionKind.ReadScreen),
            action(2, ActionKind.Screenshot),
            action(3, ActionKind.Type, problem = Problem.Blocked),
            action(40, ActionKind.Tap, client = null),
        )
        fun kinds(filter: ActivityFilter) = ActivityGrouping.sessions(actions, filter, label, agent)
            .map { session -> session.agent to session.runs.flatMap { run -> run.items.map { it.kind } } }

        assertEquals(
            listOf("Agent" to listOf(ActionKind.Tap), "Claude Code" to listOf(ActionKind.Tap, ActionKind.Type)),
            kinds(ActivityFilter.Changes),
        )
        // A session with nothing that passes the filter is left out.
        assertEquals(listOf("Claude Code" to listOf(ActionKind.ReadScreen, ActionKind.Screenshot)), kinds(ActivityFilter.ScreenViews))
        assertEquals(listOf("Claude Code" to listOf(ActionKind.Type)), kinds(ActivityFilter.Problems))
        val problems = ActivityGrouping.sessions(actions, ActivityFilter.Problems, label, agent).single()
        assertEquals(4, problems.count)
        assertEquals(1, problems.problems)
    }

    @Test
    fun namesKnownAgents() {
        assertEquals("Claude Code", ActivityGrouping.agentName("claude-code"))
        assertEquals("Codex", ActivityGrouping.agentName("codex-mcp-client"))
        assertEquals("Cursor", ActivityGrouping.agentName("cursor-vscode"))
        assertEquals("my-agent", ActivityGrouping.agentName("my-agent"))
        assertNull(ActivityGrouping.agentName(null))
        assertNull(ActivityGrouping.agentName(""))
    }

    @Test
    fun homeShowsOnlyTheLatestActions() {
        val actions = newestFirst(*Array(15) { action(it, ActionKind.Tap) })
        val state = ActivityGrouping.build(actions, ActivityFilter.All, label, agent)
        assertEquals(ActivityGrouping.RECENT_ACTIONS, state.recent.single().items.size)
        assertEquals(15, state.sessions.single().count)
    }

    @Test
    fun homeCountsConsecutiveBlockedAttemptsBeforeLimitingThePreview() {
        val window = ActivityRepository.WORKING_MS
        val now = 2 * window
        fun blocked(age: Long, app: String = "Wallet", client: String = "claude-code", reason: String = "Wallet") =
            Action(++nextId, now - age, ActionKind.Tap, "Tap", Problem.KeptOut, reason, client, app)

        val latest = blocked(0).copy(kind = ActionKind.Launch, description = "Open Wallet")
        val outsideWindow = blocked(window)
        val read = action(0, ActionKind.ReadScreen, app = "Wallet").copy(atMillis = now - window - 1)
        val breaks = listOf(
            blocked(window + 2),
            blocked(window + 3, reason = "Old Wallet"),
            blocked(window + 4, client = "claude-code-other", reason = "Old Wallet"),
            blocked(window + 5, app = "Other", client = "claude-code-other", reason = "Old Wallet"),
            blocked(window + 6, app = "Other", client = " "),
            blocked(window + 7, app = "Other", client = " "),
        )
        val last = blocked(window + 8, app = "Other")
        val actions = listOf(latest) + (1L..10L).map { blocked(it) } +
            listOf(blocked(window - 1), outsideWindow, read) + breaks +
            listOf(last, blocked(window + 9, app = "Other"), action(0, ActionKind.Tap))

        val state = ActivityGrouping.build(actions, ActivityFilter.All, label, agent)
        val items = state.recent.flatMap { it.items }

        assertEquals(listOf("Wallet", "Other"), state.recent.map { it.app })
        assertEquals(ReadCount(screens = 1, screenshots = 0, appLists = 0), state.recent.first().reads)
        assertEquals((listOf(latest, outsideWindow) + breaks + last).map { it.id }, items.map { it.id })
        assertEquals(listOf(12, 1, 1, 1, 1, 1, 1, 1, 2), items.map { it.attempts })
        assertEquals(ActivityItem(latest.id, latest.kind, latest.description, now, Problem.KeptOut, "Wallet", 12), items.first())
        assertEquals(actions.size, state.sessions.sumOf { it.count })
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
