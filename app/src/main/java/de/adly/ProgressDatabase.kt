package de.adly

import android.app.Application
import androidx.room.*

@Entity(tableName = "session")
data class Session(
    val taskId: String,
    val courseVersion: String,
    val attemptId: String,
    val optionOrder: List<Int>,
    val inExercise: Boolean = false,
    val selectedIndex: Int? = null,
    val correct: Boolean? = null,
    @PrimaryKey val slot: Int = 1,
)

@Entity(tableName = "attempts")
data class Attempt(
    @PrimaryKey val id: String,
    val taskId: String,
    val courseVersion: String,
    val timestampMillis: Long,
    val localDate: String,
    val grading: String,
    val answerIndex: Int,
    val answer: String,
    val correct: Boolean,
    val hintUsed: Boolean,
)

class OptionOrderConverter {
    @TypeConverter
    fun encode(indices: List<Int>) = indices.joinToString(",")

    @TypeConverter
    fun decode(encoded: String) = encoded.split(',').map(String::toInt)
}

@Dao
abstract class ProgressDao {
    @Query("SELECT * FROM session WHERE slot = 1")
    abstract fun current(): Session?

    @Insert
    protected abstract fun insert(attempt: Attempt)

    @Upsert
    protected abstract fun save(session: Session)

    // A delayed command from an old screen cannot overwrite a newer session.
    @Transaction
    open fun commit(expected: Session?, next: Session, attempt: Attempt?): Session {
        val stored = current()
        if (stored != expected) return checkNotNull(stored)
        if (attempt != null) insert(attempt)
        save(next)
        return next
    }
}

@Database(entities = [Attempt::class, Session::class], version = 1)
@TypeConverters(OptionOrderConverter::class)
abstract class ProgressDatabase : RoomDatabase() {
    abstract fun progress(): ProgressDao
}

open class AdlyApplication : Application() {
    open val database by lazy {
        Room.databaseBuilder(this, ProgressDatabase::class.java, "progress.db").build()
    }
}
