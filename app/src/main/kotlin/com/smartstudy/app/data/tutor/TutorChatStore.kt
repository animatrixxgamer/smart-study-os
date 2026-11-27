package com.smartstudy.app.data.tutor

import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.TutorChatDao
import com.smartstudy.core.database.TutorConversationSummary
import com.smartstudy.core.database.TutorMessageEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** One persisted citation quote (JSON payload of [TutorMessageEntity.citationsJson]). */
@Serializable
data class StoredQuote(val quote: String)

/**
 * Local-only persistence for the tutor chat.
 *
 * A chat is a *thread*: one subject, many turns. Writes happen on every send (student turn) and
 * every answer (tutor turn); the history sheet reads the grouped thread list. Room does the disk
 * I/O on its own dispatcher, so nothing here needs Dispatchers.IO.
 *
 * The JSON codec is strict by design: a malformed payload is dropped to `[]`, never crashes the
 * chat.
 */
@Singleton
class TutorChatStore @Inject constructor(
    private val dao: TutorChatDao,
    private val timeProvider: TimeProvider,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val quotesSerializer = ListSerializer(StoredQuote.serializer())

    /** One thread, oldest first. */
    fun observeConversation(conversationId: String, limit: Int = MAX_LOADED) =
        dao.observeConversation(conversationId, limit)

    /** The history list: every thread with its last activity. */
    fun observeConversations() = dao.observeConversations()

    /** Snapshot of one thread, used when opening a chat from history. */
    fun conversation(conversationId: String, limit: Int = MAX_LOADED) =
        dao.conversation(conversationId, limit)

    suspend fun saveStudentTurn(
        conversationId: String,
        subjectId: String,
        id: String,
        text: String,
    ) {
        runCatching {
            dao.insert(
                TutorMessageEntity(
                    id = id,
                    role = ROLE_STUDENT,
                    text = text,
                    citationsJson = "[]",
                    isUnsourced = false,
                    timestamp = timeProvider.now().toEpochMilli(),
                    conversationId = conversationId,
                    subjectId = subjectId,
                ),
            )
        }
    }

    suspend fun saveTutorTurn(
        conversationId: String,
        subjectId: String,
        id: String,
        text: String,
        quotes: List<String>,
        unsourced: Boolean,
    ) {
        runCatching {
            dao.insert(
                TutorMessageEntity(
                    id = id,
                    role = ROLE_TUTOR,
                    text = text,
                    citationsJson = json.encodeToString(
                        quotesSerializer,
                        quotes.map { StoredQuote(it) },
                    ),
                    isUnsourced = unsourced,
                    timestamp = timeProvider.now().toEpochMilli(),
                    conversationId = conversationId,
                    subjectId = subjectId,
                ),
            )
        }
    }

    fun decodeQuotes(payload: String): List<String> = try {
        json.decodeFromString(quotesSerializer, payload).map { it.quote }
    } catch (_: Throwable) {
        // Older build wrote something unexpected: drop the payload, keep the message.
        emptyList()
    }

    /** A fresh thread id. Millis are enough: one chat can only start one thread per millisecond. */
    fun newConversationId(): String = "chat-${timeProvider.now().toEpochMilli()}"

    suspend fun deleteConversation(conversationId: String) {
        runCatching { dao.deleteConversation(conversationId) }
    }

    /** "New chat" from the account sheet: every thread is gone for good (local-only, no undo). */
    suspend fun clearHistory() {
        runCatching { dao.clearHistory() }
    }

    companion object {
        const val ROLE_STUDENT = "student"
        const val ROLE_TUTOR = "tutor"

        /** The spec asks for "last 50 messages on init"; Room applies the limit per query. */
        const val MAX_LOADED = 50
    }
}
