package dev.fingertip.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ActivityRepositoryTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ActivityDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private var now = DAY * 30
    private val repository = ActivityRepository(db.actions()) { now }

    @After
    fun close() = db.close()

    private fun action(atMillis: Long, description: String) =
        Action(atMillis = atMillis, kind = ActionKind.Tap, description = description, agent = "claude-code", app = "com.android.settings")

    @Test
    fun addingDropsActionsOlderThanSevenDays() = runTest {
        repository.add(action(now - 8 * DAY, "eight days"))
        repository.add(action(now - 7 * DAY + 1, "just under seven days"))
        assertEquals(listOf("just under seven days"), repository.actions.first().map { it.description })

        now += 2 // Now that action is just over seven days old.
        repository.add(action(now, "now"))
        assertEquals(listOf("now"), repository.actions.first().map { it.description })
    }

    @Test
    fun pruneOnStartAndClear() = runTest {
        db.actions().insert(action(now - 10 * DAY, "old"))
        db.actions().insert(action(now - DAY, "yesterday"))
        repository.prune()
        assertEquals(listOf("yesterday"), repository.actions.first().map { it.description })

        repository.clear()
        assertEquals(emptyList<Action>(), repository.actions.first())
    }

    @Test
    fun migrationScrubsOldTextAndErrorsWithoutRemovingHistory() = runTest {
        db.actions().insert(action(now, "Private label").copy(problem = Problem.Failed, reason = "Private query"))
        ActivityDatabase.redactHistory.migrate(db.openHelper.writableDatabase)
        val item = repository.actions.first().single()
        assertEquals("Tap", item.description)
        assertEquals("Command failed", item.reason)
        assertEquals(now, item.atMillis)
    }

    @Test
    fun keepsEveryField() = runTest {
        val failed = Action(
            atMillis = now, kind = ActionKind.Type, description = "Typed “wifi”",
            problem = Problem.Failed, reason = "target node is not editable", agent = null, app = null,
        )
        repository.add(failed)
        assertEquals(listOf(failed.copy(id = 1)), repository.actions.first())
    }

    private companion object {
        val DAY = TimeUnit.DAYS.toMillis(1)
    }
}
