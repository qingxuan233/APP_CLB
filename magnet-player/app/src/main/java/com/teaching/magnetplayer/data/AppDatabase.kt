package com.teaching.magnetplayer.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val engineTaskId: Long,
    val engine: String,
    val source: String,
    val torrentPath: String = "",
    val stage: String = "BT", // MAGNET_META | BT
    val infoHash: String = "",
    val name: String,
    val fileName: String,
    val saveDir: String,
    val state: String,
    val downloaded: Long,
    val total: Long,
    val speed: Long,
    val p2pSpeed: Long = 0L,
    val p2sSpeed: Long = 0L,
    val originSpeed: Long = 0L,
    val dcdnSpeed: Long = 0L,
    val resourceCount: Int = 0,
    val errorCode: Int = 0,
    /** DISK = 落盘下载；MEMORY = 纯内存边下边播（不占存储） */
    val storageMode: String = "DISK",
    val createdAt: Long,
)

@Entity(
    tableName = "task_files",
    foreignKeys = [
        ForeignKey(
            entity = TaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("taskId"), Index(value = ["taskId", "fileIndex"], unique = true)],
)
data class TaskFileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long,
    val fileIndex: Int,
    val fileName: String,
    val subPath: String = "",
    val fileSize: Long,
    val downloaded: Long,
    val state: String,
    val isSelected: Boolean = true,
)

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long = 0L,
    val name: String,
    val source: String,
    val filePath: String,
    val fileIndex: Int = 0,
    val playedAt: Long,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    suspend fun all(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun find(id: Long): TaskEntity?

    @Query("SELECT * FROM tasks WHERE source = :source LIMIT 1")
    suspend fun findBySource(source: String): TaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(task: TaskEntity): Long

    @Query(
        """
        UPDATE tasks SET
            state = :state,
            downloaded = :downloaded,
            total = :total,
            speed = :speed,
            p2pSpeed = :p2pSpeed,
            p2sSpeed = :p2sSpeed,
            originSpeed = :originSpeed,
            dcdnSpeed = :dcdnSpeed,
            resourceCount = :resourceCount,
            errorCode = :errorCode
        WHERE id = :id
        """
    )
    suspend fun updateProgress(
        id: Long,
        state: String,
        downloaded: Long,
        total: Long,
        speed: Long,
        p2pSpeed: Long,
        p2sSpeed: Long,
        originSpeed: Long,
        dcdnSpeed: Long,
        resourceCount: Int,
        errorCode: Int,
    )

    @Query(
        """
        UPDATE tasks SET
            engineTaskId = :engineTaskId,
            torrentPath = :torrentPath,
            stage = :stage,
            infoHash = :infoHash,
            name = :name,
            fileName = :fileName,
            saveDir = :saveDir,
            state = :state,
            total = :total,
            errorCode = :errorCode
        WHERE id = :id
        """
    )
    suspend fun promoteMagnetTask(
        id: Long,
        engineTaskId: Long,
        torrentPath: String,
        stage: String,
        infoHash: String,
        name: String,
        fileName: String,
        saveDir: String,
        state: String,
        total: Long,
        errorCode: Int,
    )

    @Query("UPDATE tasks SET state = :state, errorCode = :errorCode WHERE id = :id")
    suspend fun updateState(id: Long, state: String, errorCode: Int = 0)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM tasks WHERE state = 'SUCCESS'")
    suspend fun deleteCompleted()
}

@Dao
interface TaskFileDao {
    @Query("SELECT * FROM task_files WHERE taskId = :taskId ORDER BY fileIndex ASC")
    fun observeForTask(taskId: Long): Flow<List<TaskFileEntity>>

    @Query("SELECT * FROM task_files WHERE taskId = :taskId ORDER BY fileIndex ASC")
    suspend fun listForTask(taskId: Long): List<TaskFileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(files: List<TaskFileEntity>)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY playedAt DESC")
    fun observeAll(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE filePath = :filePath LIMIT 1")
    suspend fun findByPath(filePath: String): HistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: HistoryEntity): Long

    @Query("UPDATE history SET positionMs = :positionMs, durationMs = :durationMs, playedAt = :playedAt WHERE id = :id")
    suspend fun updatePosition(id: Long, positionMs: Long, durationMs: Long, playedAt: Long)

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM history")
    suspend fun clear()
}

@Database(
    entities = [TaskEntity::class, TaskFileEntity::class, HistoryEntity::class],
    version = 4,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun taskFileDao(): TaskFileDao
    abstract fun historyDao(): HistoryDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN infoHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tasks ADD COLUMN p2pSpeed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN p2sSpeed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN originSpeed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN dcdnSpeed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN resourceCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN errorCode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE history ADD COLUMN taskId INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE history ADD COLUMN fileIndex INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS task_files (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        taskId INTEGER NOT NULL,
                        fileIndex INTEGER NOT NULL,
                        fileName TEXT NOT NULL,
                        fileSize INTEGER NOT NULL,
                        downloaded INTEGER NOT NULL,
                        state TEXT NOT NULL,
                        isSelected INTEGER NOT NULL DEFAULT 1,
                        FOREIGN KEY(taskId) REFERENCES tasks(id) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_task_files_taskId ON task_files(taskId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_task_files_taskId_fileIndex ON task_files(taskId, fileIndex)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN torrentPath TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tasks ADD COLUMN stage TEXT NOT NULL DEFAULT 'BT'")
                db.execSQL("ALTER TABLE task_files ADD COLUMN subPath TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN storageMode TEXT NOT NULL DEFAULT 'DISK'")
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "magnet-player.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                // 旧版本 schema 与当前不一致时直接重建：宁可丢失历史任务，也不能启动即崩溃
                .fallbackToDestructiveMigration()
                .build()
    }
}
