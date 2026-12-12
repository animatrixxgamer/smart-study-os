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
 *  2. Every schema change ships with a `Migration` object whose DDL matches the new entity
 *     exactly (Room validates the migrated schema at runtime). MigrationTestHelper tests are
 *     OPTIONAL for now: they require the exported schema JSON (see below), which this repo
 *     does not currently carry.
 *  3. Schema EXPORT is disabled (`exportSchema = false`). Both debug and release KSP tasks
 *     write the same `room.schemaLocation` file, and Gradle's parallel build lets them race —
 *     release read a half-written file and crashed with "Empty schema file" (CI run 36114117215).
 *     Re-enable export ONLY together with committed schemas and serial variant execution:
 *     set `exportSchema = true`, commit `core/database/schemas`, and run the two variants
 *     with `--no-parallel` (or split them into separate CI steps) until the race is fixed
 *     upstream in Room.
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
 *
 * v2 → v3 followed exactly this recipe for `tutor_messages`: a pure `CREATE TABLE` + indices
 * addition, no data moves, existing rows untouched.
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
        TutorMessageEntity::class,
        PastQuestionEntity::class,
    ],
    version = 8,
    // See the migration policy above: export raced between variants in CI ("Empty schema
    // file"). Re-enable only with committed schemas + serial variant execution.
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class StudyDatabase : RoomDatabase() {

    abstract fun contentDao(): ContentDao
    abstract fun generatedContentDao(): GeneratedContentDao
    abstract fun reviewDao(): ReviewDao
    abstract fun accountDao(): AccountDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun quizDao(): QuizDao
    abstract fun tutorChatDao(): TutorChatDao
    abstract fun pastQuestionDao(): PastQuestionDao

    companion object {
        const val NAME = "smartstudy.db"

        /**
         * v1 → v2: Mistake Vault.
         *
         * A pure column addition with a default, so it is safe on any size of database and
         * existing rows read as `false` (not in the vault). No data moves; review order changes
         * only for rows explicitly flagged later.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE flashcards ADD COLUMN in_mistake_vault INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * v2 → v3: Tutor chat history.
         *
         * A pure `CREATE TABLE` — nothing is read, moved or dropped, so it is safe at any
         * database size and leaves every existing row byte-identical. The DDL must match
         * [TutorMessageEntity] exactly (Room validates the migrated schema), including the
         * absence of column DEFAULTs: Kotlin-level defaults live in the data class, not in the
         * declared schema.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tutor_messages` (
                        `id` TEXT NOT NULL,
                        `role` TEXT NOT NULL,
                        `text` TEXT NOT NULL,
                        `citations_json` TEXT NOT NULL,
                        `is_unsourced` INTEGER NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tutor_messages_timestamp` ON `tutor_messages` (`timestamp`)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tutor_messages_role` ON `tutor_messages` (`role`)"
                )
            }
        }

        /**
         * v3 → v4: tutor threads.
         *
         * Two nullable columns only — no rebuild, no data loss. Both are nullable precisely so
         * the `ALTER TABLE` needs no DEFAULT (Room validates the schema, and Kotlin-level
         * defaults are not part of the declared DDL). Existing rows are backfilled into a single
         * `legacy` / `general` thread so a student's old chat stays readable.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `tutor_messages` ADD COLUMN `conversation_id` TEXT")
                db.execSQL("ALTER TABLE `tutor_messages` ADD COLUMN `subject_id` TEXT")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tutor_messages_conversation_id` " +
                        "ON `tutor_messages` (`conversation_id`)",
                )
                db.execSQL(
                    "UPDATE `tutor_messages` SET `conversation_id` = 'legacy', " +
                        "`subject_id` = 'general' WHERE `conversation_id` IS NULL",
                )
            }
        }

        /**
         * v4 → v5: add `mode` to quiz_attempts so past exam/CBT scores can be filtered.
         *
         * Pure column addition with a default; existing rows read as QUIZ (which is what every
         * attempt was before this column existed).
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE quiz_attempts ADD COLUMN mode TEXT NOT NULL DEFAULT 'QUIZ'")
            }
        }

        /**
         * v5 → v6: offline past-question bank.
         *
         * Pure `CREATE TABLE` — no data moves, existing rows untouched.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `past_questions` (
                        `id` TEXT NOT NULL,
                        `exam` TEXT NOT NULL,
                        `subject` TEXT NOT NULL,
                        `year` INTEGER NOT NULL,
                        `question_text` TEXT NOT NULL,
                        `options` TEXT NOT NULL,
                        `correct_option_id` TEXT NOT NULL,
                        `explanation` TEXT NOT NULL,
                        `topic` TEXT NOT NULL,
                        `difficulty` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_past_questions_exam` ON `past_questions` (`exam`)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_past_questions_subject` ON `past_questions` (`subject`)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_past_questions_year` ON `past_questions` (`year`)"
                )
                db.execSQL("ALTER TABLE quiz_questions ADD COLUMN stem TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE quiz_questions ADD COLUMN explanation TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * v6 → v7: internationalise the past-question bank.
         *
         * Adds country_code and board columns (defaulting to NG / empty) so existing rows stay
         * valid and new country/exam rows can be stored.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE past_questions ADD COLUMN country_code TEXT NOT NULL DEFAULT 'NG'")
                db.execSQL("ALTER TABLE past_questions ADD COLUMN board TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * v7 → v8: remember the four subjects a JAMB mock was built from, so its retake can
         * rebuild the same paper instead of guessing. Nullable, so every other quiz keeps NULL.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE quizzes ADD COLUMN mock_subjects TEXT")
            }
        }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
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
        fallbackToDestructiveMigration()
        callback()
    }
    return this
}

/** Column list reused by the integrity worker's orphan queries. */
internal fun SupportSQLiteDatabase.hasTable(table: String): Boolean =
    query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { it.moveToFirst() }
