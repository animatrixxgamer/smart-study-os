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
 * One tutor chat turn, persisted locally (schema v3).
 *
 * Chat history is **device-local by design**: no server sync, no backup export (see
 * `backup_rules.xml` policy and `AccountDao.wipeUserContent`). The student's questions can
 * reveal what they are studying, so the row set is wiped on sign-out (see
 * `TutorChatDao.wipeAll`) rather than synced anywhere.
 *
 * The schema mirrors the v1/v2 conventions: TEXT id (UUIDv7-style), Long epoch-millis
 * timestamp, and the only free-form content column is [text]. Citations are stored as a JSON
 * array of verbatim quotes — an *opaque payload* on purpose. Full citation rows
 * (`claim_citations`) would tie chat turns into the grounding FK graph; a chat is ephemeral
 * conversation, and quoting is all the UI renders.
 */
@Entity(
    tableName = "tutor_messages",
    indices = [Index("timestamp"), Index("role")],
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
)

@Dao
interface TutorChatDao {

    /** Newest-last feed for the chat screen; the id tiebreaker keeps the sort stable. */
    @Query("SELECT * FROM tutor_messages ORDER BY timestamp ASC, id ASC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<TutorMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: TutorMessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(messages: List<TutorMessageEntity>)

    /** "New chat": wipes the thread. The conversation is intentionally unrecoverable. */
    @Query("DELETE FROM tutor_messages")
    suspend fun wipeAll()

    /** Sign-out / account-deletion path: chat is local-only, so it dies with the session. */
    @Query("DELETE FROM tutor_messages")
    suspend fun clearHistory()
}
