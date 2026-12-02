package com.habitbridge.data

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@Database(
  entities = [
    TargetAppEntity::class,
    AllowlistEntity::class,
    SwapLogEntity::class,
    QuickNoteEntity::class,
    UsageDailyEntity::class,
    SettingsEntity::class,
    VocabEntity::class,
  ],
  version = 1,
  exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
  abstract fun targets(): TargetDao
  abstract fun allowlist(): AllowlistDao
  abstract fun logs(): SwapLogDao
  abstract fun notes(): QuickNoteDao
  abstract fun usage(): UsageDao
  abstract fun settings(): SettingsDao
  abstract fun vocab(): VocabDao

  /**
   * Inserts the default settings row and the starter deck if missing. Idempotent (fixed ids,
   * IGNORE on conflict), so callers that race the open callback can run it themselves.
   */
  suspend fun ensureSeeded() {
    if (settings().get() == null) settings().upsert(SettingsEntity())
    if (vocab().count() == 0) vocab().insertAll(VocabSeed.items)
  }

  companion object {
    const val NAME = "habitbridge.db"

    @Volatile private var instance: AppDatabase? = null

    fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
      instance ?: build(context.applicationContext).also { instance = it }
    }

    private fun build(context: Context): AppDatabase {
      lateinit var db: AppDatabase
      db = Room.databaseBuilder(context, AppDatabase::class.java, NAME)
        // No destructive fallback: local-only data cannot be recovered (PRD §5).
        .addCallback(object : Callback() {
          override fun onCreate(sqlite: SupportSQLiteDatabase) {
            seedAsync(db)
          }
          override fun onOpen(sqlite: SupportSQLiteDatabase) {
            seedAsync(db)
          }
        })
        .build()
      return db
    }

    // DAOs cannot be used while the callback runs (the database is still opening), so seeding is async.
    // Readers that may run before it finishes call ensureSeeded() themselves (HabitRepository.nextVocab).
    private fun seedAsync(db: AppDatabase) {
      CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        runCatching { db.ensureSeeded() }.onFailure { Log.e("HabitBridge/DB", "seed failed", it) }
      }
    }
  }
}
