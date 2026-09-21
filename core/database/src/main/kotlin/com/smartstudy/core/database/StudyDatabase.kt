package com.smartstudy.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Local database.
 *
 * ## Migration policy (non-negotiable for a shipping app)
 *  1. **Never** use `fallbackToDestructiveMigration()` in a release build. It silently deletes a
 *     student's semester of work; it is acceptable only for a debug-only flag.
 *  2. Every schema change ships with a `Migration` object and a `MigrationTestHelper` test that
 *     opens the exported schema at version *n* and migrates to *n+1*.
 *  3. Schemas are exported to `core/database/schemas` and committed. `./gradlew
 *     :core:database:assembleDebug` regenerates them; review the diff like code.
 *  4. Column drops are two-phase: stop writing in release N, drop the column in release N+1.
 *  5. Destructive-only cases (renaming a table with data we can rebuild, e.g. chunk text) must be
 *     provably rebuildable from the server; otherwise write a real migration.
 *
 * ### Adding version 2 (worked example)
 * ```kotlin
 * val MIGRATION_1_2 = object : Migration(1, 2) {
 *     override fun migrate(db: SupportSQLiteDatabase) {
 *         db.execSQL("ALTER TABLE flashcards ADD COLUMN leech_flagged INTEGER NOT NULL DEFAULT 0")
 *         db.execSQL("CREATE INDEX IF NOT EXISTS index_flashcards_leech_flagged ON flashcards(leech_flagged)")
 *     }
 * }
 * ```
 * then add it to [StudyDatabase.MIGRATIONS] and write the test:
 * ```kotlin
 * @Test fun migrates1To2() {
 *     helper.createDatabase(TEST_DB, 1).apply { close() }
 *     helper.runMigrationsAndValidate(TEST_DB, 2, true, MIGRATION_1_2)
 * }
 * ```
 */
@Database(
    entities = [
        UserEntity::class,
        SubjectEntity::class,
        MaterialEntity::class,
        SourceChunkEntity::class,
        GeneratedClaimEntity::class,
        ClaimCitationEntity::class,
        ProvenanceEntity::class,
        NoteEntity::class,
        FlashcardEntity::class,
        SchedulingEntity::class,
        ReviewLogEntity::class,
        DeckEntity::class,
        QuizEntity::class,
        QuizQuestionEntity::class,
        QuizAttemptEntity::class,
        QuizAnswerEntity::class,
        DeadlineEntity::class,
        StudyPlanEntity::class,
        StudyPlanBlockEntity::class,
        PomodoroSessionEntity::class,
        XpEventEntity::class,
        UserAchievementEntity::class,
        StudyStreakEntity::class,
        EntitlementCacheEntity::class,
        PurchaseTokenEntity::class,
        ScanQuotaEntity::class,
        SyncQueueEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class StudyDatabase : RoomDatabase() {

    abstract fun contentDao(): ContentDao
    abstract fun generatedContentDao(): GeneratedContentDao
    abstract fun reviewDao(): ReviewDao
    abstract fun accountDao(): AccountDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun quizDao(): QuizDao

    companion object {
        const val NAME = "smartstudy.db"

        /**
         * v1 → v2: Mistake Vault.
         *
         * A pure column addition with a default, so it is safe on any size of database and
         * existing rows read as `false` (not in the vault). No data moves; review order changes
         * only for rows explicitly flagged later. Rebuild `core/database/schemas` via
         * `./gradlew :core:database:assembleDebug` and commit the new schema json.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE flashcards ADD COLUMN in_mistake_vault INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)
    }
}

/**
 * Enum converters. Stored as the enum *name*, never as ordinal: reordering an enum in a future
 * release must not silently reinterpret existing rows.
 */
class Converters {

    @TypeConverter fun claimOwnerToString(value: ClaimOwner): String = value.name
    @TypeConverter fun stringToClaimOwner(value: String): ClaimOwner =
        ClaimOwner.entries.firstOrNull { it.name == value } ?: ClaimOwner.NOTE
}

/** Registers a debug-only destructive fallback. Never call this in a release variant. */
internal fun androidx.room.RoomDatabase.Builder<StudyDatabase>.allowDestructiveOnlyInDebug(
    isDebug: Boolean,
    callback: () -> Unit = {},
): androidx.room.RoomDatabase.Builder<StudyDatabase> {
    if (isDebug) {
        fallbackToDestructiveMigration(dropAllTables = false)
        callback()
    }
    return this
}

/** Column list reused by the integrity worker's orphan queries. */
internal fun SupportSQLiteDatabase.hasTable(table: String): Boolean =
    query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { it.moveToFirst() }
