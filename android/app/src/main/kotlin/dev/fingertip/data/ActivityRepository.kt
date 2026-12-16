package dev.fingertip.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.TimeUnit

enum class ActionKind {
    Tap, Swipe, Scroll, Type, Key, Launch, ReadScreen, Screenshot, ListApps, Other;

    /** Reads only look at the phone, so the lists fold them into one quiet line. */
    val isRead: Boolean get() = this == ReadScreen || this == Screenshot || this == ListApps

    companion object {
        fun of(command: String): ActionKind = when (command) {
            "tap" -> Tap
            "swipe" -> Swipe
            "scroll" -> Scroll
            "type" -> Type
            "key" -> Key
            "launch" -> Launch
            "ui_tree" -> ReadScreen
            "screenshot" -> Screenshot
            "list_apps" -> ListApps
            else -> Other
        }
    }
}

/** [Blocked]: control was paused. [KeptOut]: a blocked app was on screen or was the app to open. */
enum class Problem { Blocked, Failed, KeptOut }

/**
 * One command from an agent, described for the user. [problem] is null when it worked; [reason] is the
 * phone's error text for a failed command, or the blocked app's label for [Problem.KeptOut]. [agent] is
 * the MCP client name that the computer sent, and [app] the package in front when the command ran, or
 * the blocked app that kept it out.
 */
@Entity(tableName = "actions", indices = [Index("atMillis")])
data class Action(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val atMillis: Long,
    val kind: ActionKind,
    val description: String,
    val problem: Problem? = null,
    val reason: String? = null,
    val agent: String? = null,
    val app: String? = null,
)

@Dao
interface ActionDao {
    @Insert
    suspend fun insert(action: Action)

    @Query("SELECT * FROM actions ORDER BY atMillis DESC, id DESC")
    fun newestFirst(): Flow<List<Action>>

    @Query("DELETE FROM actions WHERE atMillis < :before")
    suspend fun deleteBefore(before: Long)

    @Query("DELETE FROM actions")
    suspend fun deleteAll()
}

@Database(entities = [Action::class], version = 2, exportSchema = false)
abstract class ActivityDatabase : RoomDatabase() {
    abstract fun actions(): ActionDao

    companion object {
        fun open(context: Context): ActivityDatabase =
            Room.databaseBuilder(context, ActivityDatabase::class.java, "activity.db")
                .addMigrations(redactHistory)
                .build()

        // Keep timestamps and groups. Old descriptions and failures included user content.
        internal val redactHistory = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE actions SET description = kind, reason = CASE " +
                    "WHEN problem = 'Failed' THEN 'Command failed' ELSE reason END")
            }
        }
    }
}

/** The actions of the last [KEEP_MS], kept on this phone only. Screenshots are never stored. */
class ActivityRepository(private val dao: ActionDao, private val clock: () -> Long = System::currentTimeMillis) {
    val actions: Flow<List<Action>> = dao.newestFirst()

    suspend fun add(action: Action) {
        dao.insert(action)
        prune()
    }

    suspend fun prune() = dao.deleteBefore(clock() - KEEP_MS)

    suspend fun clear() = dao.deleteAll()

    companion object {
        val KEEP_MS = TimeUnit.DAYS.toMillis(7)
        val WORKING_MS = TimeUnit.SECONDS.toMillis(30)
    }
}
