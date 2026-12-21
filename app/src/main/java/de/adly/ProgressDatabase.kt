package de.adly

import android.app.Application
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.serialization.json.Json

// Kept intact for the standalone exercise from v1.
@Entity(tableName = "session")
data class LegacySession(
    val taskId: String,
    val courseVersion: String,
    val attemptId: String,
    val optionOrder: String,
    val inExercise: Boolean,
    val selectedIndex: Int?,
    val correct: Boolean?,
    @PrimaryKey val slot: Int,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "mission_runs")
data class Session(
    @PrimaryKey val runId: String,
    val courseVersion: String,
    val missionId: String,
    val taskId: String,
    val steps: Map<String, Step>,
    val inExercise: Boolean = false,
    val summary: Boolean = false,
    val completedAt: Long? = null,
    val revision: String? = null,
    val legacySteps: String? = null,
    val variantId: String? = null,
    @ColumnInfo(defaultValue = "0") val plays: Int = 0,
) {
    val started get() = runId.isNotEmpty()
    val current get() = steps.getValue(taskId)
    val finishedCount get() = steps.values.count { it.done }
}

@Entity(tableName = "attempts")
data class Attempt(
    @PrimaryKey val id: String,
    val taskId: String,
    val courseVersion: String,
    val timestampMillis: Long,
    val localDate: String,
    val grading: String,
    val answerIndex: Int?,
    val answer: String?,
    val correct: Boolean?,
    val hintUsed: Boolean,
    val runId: String?,
    val retry: Boolean,
    val revision: String?,
    val checks: String?,
)

class StepsConverter {
    @TypeConverter fun encode(steps: Map<String, Step>) = Json.encodeToString(steps)
    @TypeConverter fun decode(encoded: String) = Json.decodeFromString<Map<String, Step>>(encoded)
}

data class Completion(val missionId: String, val courseVersion: String, val revision: String?, val completedAt: Long)

@Entity(tableName = "daily_state")
data class DailyRecord(@PrimaryKey val slot: Int = 1, val payload: String)

@Entity(tableName = "practice_events")
data class PracticeEvent(@PrimaryKey val id: String, val sessionId: String, val kind: String,
    val material: String, val day: Long, val rating: String?, val correct: Boolean?,
    val supported: Boolean, val detail: String, val revision: String = "04.1")

@Entity(tableName = "bonus_state")
data class BonusRecord(@PrimaryKey val id: String, val payload: String)

@Dao
abstract class ProgressDao {
    @Query("SELECT * FROM bonus_state WHERE id=:id")
    abstract fun bonus(id: String): BonusRecord?

    @Upsert protected abstract fun saveBonus(row: BonusRecord)

    @Transaction
    open fun commitBonus(expected: BonusRecord?, next: BonusRecord): BonusRecord {
        val current = bonus(next.id)
        if (current != expected) return checkNotNull(current)
        saveBonus(next)
        return next
    }

    @Query("SELECT * FROM mission_runs WHERE missionId=:mission AND courseVersion=:version ORDER BY rowid DESC LIMIT 1")
    abstract fun current(mission: String, version: String): Session?

    @Query("SELECT missionId, courseVersion, revision, completedAt FROM mission_runs WHERE completedAt IS NOT NULL ORDER BY rowid DESC")
    abstract fun history(): List<Completion>

    @Query("SELECT * FROM daily_state WHERE slot=1")
    abstract fun record(): DailyRecord?
    @Upsert abstract fun saveDaily(row: DailyRecord)
    @Insert abstract fun log(event: PracticeEvent)
    @Query("SELECT count(*) FROM practice_events WHERE kind=:kind")
    abstract fun countEvents(kind: String): Int
    @Query("SELECT * FROM mission_runs WHERE courseVersion=:version ORDER BY rowid")
    abstract fun runs(version: String): List<Session>
    @Query("SELECT * FROM attempts WHERE courseVersion=:version AND runId IS NOT NULL ORDER BY rowid")
    abstract fun attempts(version: String): List<Attempt>

    @Transaction
    open fun store(expected: DailyRecord?, next: DailyRecord, event: PracticeEvent?): Boolean {
        if (record() != expected) return false
        if (event != null) log(event)
        saveDaily(next)
        return true
    }

    @Insert protected abstract fun insert(attempt: Attempt)
    @Upsert protected abstract fun save(session: Session)

    @Transaction
    open fun commit(expected: Session, next: Session, attempt: Attempt?, update: (() -> Unit)? = null): Session {
        val stored = current(expected.missionId, expected.courseVersion)
        if (stored != expected.takeIf { it.started }) return checkNotNull(stored)
        if (attempt != null) insert(attempt)
        save(next)
        update?.invoke()
        return next
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE mission_runs (runId TEXT NOT NULL PRIMARY KEY, courseVersion TEXT NOT NULL,
            missionId TEXT NOT NULL, taskId TEXT NOT NULL, steps TEXT NOT NULL,
            inExercise INTEGER NOT NULL, summary INTEGER NOT NULL, completedAt INTEGER)""")
        // Self-assessments have no automatic verdict or choice index.
        db.execSQL("""CREATE TABLE new_attempts (id TEXT NOT NULL PRIMARY KEY, taskId TEXT NOT NULL,
            courseVersion TEXT NOT NULL, timestampMillis INTEGER NOT NULL, localDate TEXT NOT NULL,
            grading TEXT NOT NULL, answerIndex INTEGER, answer TEXT, correct INTEGER,
            hintUsed INTEGER NOT NULL, runId TEXT, retry INTEGER NOT NULL)""")
        db.execSQL("""INSERT INTO new_attempts SELECT id,taskId,courseVersion,timestampMillis,
            localDate,grading,answerIndex,answer,correct,hintUsed,NULL,0 FROM attempts""")
        db.execSQL("DROP TABLE attempts")
        db.execSQL("ALTER TABLE new_attempts RENAME TO attempts")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE mission_runs ADD COLUMN revision TEXT")
        db.execSQL("ALTER TABLE mission_runs ADD COLUMN legacySteps TEXT")
        db.execSQL("ALTER TABLE attempts ADD COLUMN revision TEXT")
        db.execSQL("ALTER TABLE attempts ADD COLUMN checks TEXT")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE mission_runs ADD COLUMN variantId TEXT")
        db.execSQL("ALTER TABLE mission_runs ADD COLUMN plays INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE daily_state (slot INTEGER NOT NULL PRIMARY KEY, payload TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE practice_events (id TEXT NOT NULL PRIMARY KEY, sessionId TEXT NOT NULL,
            kind TEXT NOT NULL, material TEXT NOT NULL, day INTEGER NOT NULL, rating TEXT, correct INTEGER,
            supported INTEGER NOT NULL, detail TEXT NOT NULL, revision TEXT NOT NULL)""")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE bonus_state (id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)")
    }
}

@Database(entities = [Attempt::class, LegacySession::class, Session::class, DailyRecord::class,
    PracticeEvent::class, BonusRecord::class], version = 6)
@TypeConverters(StepsConverter::class)
abstract class ProgressDatabase : RoomDatabase() {
    abstract fun progress(): ProgressDao
}

open class AdlyApplication : Application() {
    open fun clock(): java.time.Clock = java.time.Clock.systemDefaultZone()
    open val database by lazy {
        Room.databaseBuilder(this, ProgressDatabase::class.java, "progress.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build()
    }
}
