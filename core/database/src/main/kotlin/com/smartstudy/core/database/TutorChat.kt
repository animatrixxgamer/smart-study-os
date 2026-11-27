package com.smartstudy.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One tutor chat turn, persisted locally (schema v4).
 *
 * Chat history is **device-local by design**: no server sync, no backup export (see
 * `backup_rules.xml` policy and `AccountDao.wipeUserContent`). The student's questions can
 * reveal what they are studying, so the row set is wiped on sign-out (see
 * `TutorChatDao.wipeAll`) rather than synced anywhere.
 *
 * v4 added [conversationId] and [subjectId]: a chat is now one thread about one subject, and the
 * Tutor tab can list past threads instead of silently keeping the last 50 messages in one blob.
 * Both columns are nullable so the migration is a plain `ALTER TABLE` with no table rebuild; the
 * v3→v4 migration backfills existing rows as `legacy` / `general`.
 */
@Entity(
    tableName = "tutor_messages",
    indices = [Index("timestamp"), Index("role"), Index("conversation_id")],
)
data class TutorMessageEntity(
    @PrimaryKey val id: String,
    /** "student" | "tutor" — kept as TEXT so adding roles never needs a migration. */
    val role: String,
    val text: String,
    /** JSON array of verbatim source quotes backing a tutor answer; empty for student turns. */
    @ColumnInfo(name = "citations_json") val citationsJson: String = "[]",
    /** True when the tutor answered from general knowledge (nothing found in the material). */
    @ColumnInfo(name = "is_unsourced") val isUnsourced: Boolean = false,
    val timestamp: Long,
    /** Thread this turn belongs to; null only for rows written before v4. */
    @ColumnInfo(name = "conversation_id") val conversationId: String? = null,
    /** Subject the thread was started under (see `Subjects.byId`); null for pre-v4 rows. */
    @ColumnInfo(name = "subject_id") val subjectId: String? = null,
)

/** Projection for the chat-history list: one row per thread, newest activity first. */
data class TutorConversationSummary(
    val conversationId: String,
    val subjectId: String,
    val lastAt: Long,
    val messageCount: Int,
)

@Dao
interface TutorChatDao {

    /** Newest-last feed for one thread; the id tiebreaker keeps the sort stable. */
    @Query(
        "SELECT * FROM tutor_messages WHERE conversation_id = :conversationId " +
            "ORDER BY timestamp ASC, id ASC LIMIT :limit",
    )
    fun observeConversation(conversationId: String, limit: Int = 200): Flow<List<TutorMessageEntity>>

    /** Every thread, newest activity first — the history sheet. */
    @Query(
        """
        SELECT conversation_id AS conversationId,
               COALESCE(subject_id, 'general') AS subjectId,
               MAX(timestamp) AS lastAt,
               COUNT(*) AS messageCount
        FROM tutor_messages
        WHERE conversation_id IS NOT NULL
        GROUP BY conversation_id
        ORDER BY lastAt DESC
        """,
    )
    fun observeConversations(): Flow<List<TutorConversationSummary>>

    @Query(
        "SELECT * FROM tutor_messages WHERE conversation_id = :conversationId " +
            "ORDER BY timestamp ASC, id ASC LIMIT :limit",
    )
    fun conversation(conversationId: String, limit: Int = 200): Flow<List<TutorMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: TutorMessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(messages: List<TutorMessageEntity>)

    /** "New chat": wipes every thread. The conversation is intentionally unrecoverable. */
    @Query("DELETE FROM tutor_messages")
    suspend fun wipeAll()

    /** Deletes one thread from the history list. */
    @Query("DELETE FROM tutor_messages WHERE conversation_id = :conversationId")
    suspend fun deleteConversation(conversationId: String)

    /** Sign-out / account-deletion path: chat is local-only, so it dies with the session. */
    @Query("DELETE FROM tutor_messages")
    suspend fun clearHistory()
}
