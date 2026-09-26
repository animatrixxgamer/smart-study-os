package com.smartstudy.app.ui.tutor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.auth.AccountStore
import com.smartstudy.app.data.tutor.TutorChatStore
import com.smartstudy.core.ai.AiClient
import com.smartstudy.core.ai.ContextSelector
import com.smartstudy.core.ai.TutorRequest
import com.smartstudy.core.ai.TutorTurn
import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.ContentDao
import com.smartstudy.core.database.SourceChunkEntity
import com.smartstudy.core.database.TutorMessageEntity
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.SourceChunk
import com.smartstudy.core.model.SubjectId
import com.smartstudy.core.model.UserId
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Tutor chat state holder.
 *
 * Grounding: the student's own material is retrieved **on-device** — every stored chunk is
 * scored against the question with a light lexical overlap and the top hits (within a token
 * budget) are passed to the [AiClient] as context. The server proxy keeps doing retrieval
 * its own way; the request shape is identical, so the swap is invisible to the UI.
 *
 * Honesty: failures carry the [AppError] taxonomy so the screen can say "no AI connection
 * configured" versus "answer blocked" versus "network down" — and offer a real retry —
 * instead of a bare "couldn't answer".
 */
@HiltViewModel
class TutorViewModel @Inject constructor(
    private val aiClient: AiClient,
    private val timeProvider: TimeProvider,
    private val accountStore: AccountStore,
    private val contentDao: ContentDao,
    private val chatStore: TutorChatStore,
) : ViewModel() {

    data class Message(
        val id: String,
        val fromStudent: Boolean,
        val text: String,
        /** Server retrieval found nothing: display the general-knowledge banner. */
        val unsourced: Boolean = false,
        /** Verbatim quotes from the student's material backing this answer. */
        val sourceQuotes: List<String> = emptyList(),
        /** A failure the screen renders as an honest, retryable error card. */
        val failed: Boolean = false,
        /** Stable taxonomy key the screen maps to a localized explanation. */
        val errorKey: com.smartstudy.core.common.ErrorKey? = null,
        /** True only for the live session's latest tutor answer — drives the word-by-word reveal. */
        val isNew: Boolean = false,
    ) {
        val canRetry: Boolean get() = failed && (errorKey == null || RETRYABLE_KEYS.contains(errorKey))
    }

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Last N turns only — the server re-budgets context per question. */
    private var history: List<TutorTurn> = emptyList()

    /** The most recent student question, kept so the screen's Retry can re-ask it. */
    private var lastQuestion: String? = null

    init {
        // Load the last MAX_LOADED messages from Room once; writes below keep the UI current.
        viewModelScope.launch {
            val entities = chatStore.observeRecent(TutorChatStore.MAX_LOADED).first()
            _messages.value = entities.map { it.toMessage() }
            history = entities.mapNotNull { entity ->
                when (entity.role) {
                    TutorChatStore.ROLE_STUDENT -> TutorTurn(TutorTurn.Role.STUDENT, entity.text)
                    TutorChatStore.ROLE_TUTOR -> TutorTurn(TutorTurn.Role.TUTOR, entity.text)
                    else -> null
                }
            }.takeLast(MAX_HISTORY_TURNS)
        }
    }

    private fun TutorMessageEntity.toMessage() = Message(
        id = id,
        fromStudent = role == TutorChatStore.ROLE_STUDENT,
        text = text,
        unsourced = isUnsourced,
        sourceQuotes = chatStore.decodeQuotes(citationsJson),
    )

    fun newChat() {
        viewModelScope.launch {
            chatStore.startNewChat()
            _messages.value = emptyList()
            history = emptyList()
            lastQuestion = null
        }
    }

    fun send(question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty() || _busy.value) return
        lastQuestion = trimmed
        ask(trimmed)
    }

    /** Re-asks the last student question after a failure (Retry button). */
    fun retryLast() {
        val question = lastQuestion ?: return
        if (_busy.value) return
        ask(question)
    }

    private fun ask(question: String) {
        val studentMessage = Message(id = "q${timeProvider.now().toEpochMilli()}", fromStudent = true, text = question)
        _messages.value = _messages.value + studentMessage
        viewModelScope.launch { chatStore.saveStudentTurn(studentMessage.id, question) }
        viewModelScope.launch {
            _busy.value = true
            val profile = accountStore.profile.first()
            val context = retrieve(question)
            val response = aiClient.answerTutorQuestion(
                TutorRequest(
                    userId = UserId(profile?.uid ?: "local-user"),
                    subjectId = SubjectId("default-subject"),
                    context = context,
                    question = question,
                    history = history.takeLast(MAX_HISTORY_TURNS),
                    languageTag = Locale.getDefault().toLanguageTag(),
                    clientRequestId = "tutor:${timeProvider.now().toEpochMilli()}",
                ),
            )
            when (response) {
                is Outcome.Success -> {
                    val tutorResponse = response.value
                    val answerText = tutorResponse.answer.claims.joinToString("\n\n") { it.text }
                    val quotes = tutorResponse.answer.claims
                        .flatMap { claim -> claim.citations.mapNotNull { it.quote } }
                        .distinct()
                        .take(MAX_SHOWN_QUOTES)
                    val tutorMessage = Message(
                        id = "a${timeProvider.now().toEpochMilli()}",
                        fromStudent = false,
                        text = answerText,
                        unsourced = tutorResponse.answeredWithoutSources,
                        sourceQuotes = quotes,
                        isNew = true,
                    )
                    // Only the newest answer types itself in; earlier ones render statically.
                    _messages.value = _messages.value.map { it.copy(isNew = false) } + tutorMessage
                    chatStore.saveTutorTurn(
                        id = tutorMessage.id,
                        text = answerText,
                        quotes = quotes,
                        unsourced = tutorResponse.answeredWithoutSources,
                    )
                    history = history + TutorTurn(TutorTurn.Role.STUDENT, question) +
                        TutorTurn(TutorTurn.Role.TUTOR, answerText)
                }

                is Outcome.Failure -> {
                    _messages.value = _messages.value + Message(
                        id = "e${timeProvider.now().toEpochMilli()}",
                        fromStudent = false,
                        text = "",
                        failed = true,
                        errorKey = response.error.key,
                    )
                }
            }
            _busy.value = false
        }
    }

    /**
     * Light on-device retrieval: score every stored chunk against the question's terms and
     * hand the model only what fits the budget. A library with no material yields an empty
     * context, which the prompt + [TutorResponse.answeredWithoutSources] handle honestly.
     */
    private suspend fun retrieve(question: String): List<SourceChunk> {
        val terms = question.lowercase()
            .split(Regex("\\W+"))
            .filter { it.length >= MIN_TERM_LENGTH }
            .toSet()
        if (terms.isEmpty()) return emptyList()
        val entities = contentDao.allChunks()
        if (entities.isEmpty()) return emptyList()
        val candidates = entities.map { it.toDomain() to overlapScore(terms, it.text) }
        return ContextSelector.select(
            candidates = candidates,
            tokenBudget = RETRIEVAL_TOKEN_BUDGET,
            maxChunks = RETRIEVAL_MAX_CHUNKS,
        ).chunks
    }

    /** Share of the question's terms found in the chunk (simple, fast, on-device). */
    private fun overlapScore(terms: Set<String>, text: String): Double {
        if (terms.isEmpty()) return 0.0
        val haystack = text.lowercase()
        var hits = 0
        terms.forEach { term -> if (haystack.contains(term)) hits++ }
        return hits.toDouble() / terms.size
    }

    private fun SourceChunkEntity.toDomain() = SourceChunk(
        id = com.smartstudy.core.model.ChunkId(id),
        materialId = MaterialId(materialId),
        userId = UserId("local-user"),
        ordinal = ordinal,
        text = text,
        page = page,
        charStart = charStart,
        charEnd = charEnd,
        tokenEstimate = tokenEstimate,
    )

    private companion object {
        const val MAX_HISTORY_TURNS = 6
        const val MAX_SHOWN_QUOTES = 3
        const val MIN_TERM_LENGTH = 3
        const val RETRIEVAL_TOKEN_BUDGET = 3_000
        const val RETRIEVAL_MAX_CHUNKS = 12
        private val RETRYABLE_KEYS = setOf(
            com.smartstudy.core.common.ErrorKey.NETWORK_UNAVAILABLE,
            com.smartstudy.core.common.ErrorKey.NETWORK_TIMEOUT,
            com.smartstudy.core.common.ErrorKey.AI_PROVIDER_UNAVAILABLE,
            com.smartstudy.core.common.ErrorKey.RATE_LIMITED,
            com.smartstudy.core.common.ErrorKey.UNKNOWN,
        )
    }
}
