package com.adir.wascheduler

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity
data class Task(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val message: String,
    val recipient: String,
    val hour: Int,
    val minute: Int,
    val days: Int,
    val enabled: Boolean = true,
    val nextAt: Long = 0
) {
    val isPhone get() = recipient.matches(Regex("\\d{8,15}"))
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM Task ORDER BY hour, minute") fun observe(): Flow<List<Task>>
    @Query("SELECT * FROM Task") suspend fun all(): List<Task>
    @Query("SELECT * FROM Task WHERE id = :id") suspend fun get(id: Int): Task?
    @Upsert suspend fun save(task: Task): Long
    @Delete suspend fun delete(task: Task)
}

@Database(entities = [Task::class], version = 1, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun tasks(): TaskDao
    companion object {
        @Volatile private var instance: Db? = null
        fun dao(c: Context): TaskDao = (instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "tasks.db")
                .build().also { instance = it }
        }).tasks()
    }
}
