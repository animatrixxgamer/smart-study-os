package com.smartstudy.app.ui.tutor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.auth.AccountStore
import com.smartstudy.app.data.subject.StudySubject
import com.smartstudy.app.data.subject.Subjects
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
import com.smartstudy.core.entitlement.AccessDecision
import com.smartstudy.core.entitlement.EntitlementRepository
import com.smartstudy.core.entitlement.EntitlementResolver
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.PremiumFeature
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
 * ### A chat is subject-scoped
 * The old screen hard-coded `SubjectId("default-subject")` and kept one endless thread. Now the
 * first thing the student does is pick (or type) a subject; that subject is sent with every
 * request and stored on every turn, so history can be grouped and reopened per thread.
 *
 * ### Grounding
 * The student's own material is retrieved **on-device** — every stored chunk is scored against
 * the question with a light lexical overlap and the top hits (within a token budget) are passed
 * to the [AiClient] as context.
 *
 * ### Honesty
 * Failures carry the [AppError] taxonomy so the screen can say "no AI connection configured"
 * versus "answer blocked" versus "network down" — and offer a real retry.
 */
@HiltViewModel
class TutorViewModel @Inject constructor(
    private val aiClient: AiClient,
    private val timeProvider: TimeProvider,
    private val accountStore: AccountStore,
    private val contentDao: ContentDao,
    private val chatStore: TutorChatStore,
    private val entitlementRepository: EntitlementRepository,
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

    /** One past thread, ready for the history sheet. */
    data class ChatSummary(
        val id: String,
        val subject: StudySubject,
        val lastAtMillis: Long,
        val messageCount: Int,
    )

    data class UiState(
        /** Null until the student picks a subject: the screen shows the picker. */
        val subject: StudySubject? = null,
        val conversationId: String = "",
        val messages: List<Message> = emptyList(),
        val chats: List<ChatSummary> = emptyList(),
        val busy: Boolean = false,
        val historyOpen: Boolean = false,
        /**
         * The composer's text lives here, not in the screen: a paywalled send must not throw
         * away the question the student just typed.
         */
        val draft: String = "",
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** True once a Premium-only action was tapped; the route opens the paywall and clears it. */
    private val _paywallRequest = MutableStateFlow(false)
    val paywallRequest: StateFlow<Boolean> = _paywallRequest.asStateFlow()

    fun acknowledgePaywall() {
        _paywallRequest.value = false
    }

    fun updateDraft(text: String) {
        _state.value = _state.value.copy(draft = text)
    }

    /** Last N turns only — the server re-budgets context per question. */
    private var history: List<TutorTurn> = emptyList()

    /** The most recent student question, kept so the screen's Retry can re-ask it. */
    private var lastQuestion: String? = null

    init {
        // The history list is live: every turn written below re-emits the grouped threads.
        viewModelScope.launch {
            chatStore.observeConversations().collect { rows ->
                _state.value = _state.value.copy(
                    chats = rows.map { row ->
                        ChatSummary(
                            id = row.conversationId,
                            subject = Subjects.byId(row.subjectId),
                            lastAtMillis = row.lastAt,
                            messageCount = row.messageCount,
                        )
                    },
                )
            }
        }
    }

    /** Starts a new thread about [subject]. */
    fun chooseSubject(subject: StudySubject) {
        if (_state.value.busy) return
        history = emptyList()
        lastQuestion = null
        _state.value = _state.value.copy(
            subject = subject,
            conversationId = chatStore.newConversationId(),
            messages = emptyList(),
            historyOpen = false,
            draft = "",
        )
    }

    /** Reopens a thread from history. */
    fun openChat(conversationId: String) {
        if (_state.value.busy || conversationId.isBlank()) return
        viewModelScope.launch {
            val entities = chatStore.conversation(conversationId).first()
            val subject = Subjects.byId(entities.firstOrNull()?.subjectId ?: Subjects.GENERAL.id)
            history = entities.mapNotNull { entity -> entity.toTurn() }.takeLast(MAX_HISTORY_TURNS)
            lastQuestion = entities.lastOrNull { it.role == TutorChatStore.ROLE_STUDENT }?.text
            _state.value = _state.value.copy(
                subject = subject,
                conversationId = conversationId,
                messages = entities.map { it.toMessage() },
                historyOpen = false,
            )
        }
    }

    /** Same subject, empty thread. Past threads stay in history. */
    fun newChat() {
        val subject = _state.value.subject ?: return
        chooseSubject(subject)
    }

    fun deleteChat(conversationId: String) {
        viewModelScope.launch {
            chatStore.deleteConversation(conversationId)
            if (_state.value.conversationId == conversationId) {
                _state.value = _state.value.copy(
                    subject = null,
                    conversationId = "",
                    messages = emptyList(),
                )
                history = emptyList()
                lastQuestion = null
            }
        }
    }

    /** Back to the picker; the current thread stays saved. */
    fun changeSubject() {
        if (_state.value.busy) return
        _state.value = _state.value.copy(subject = null, historyOpen = false)
        history = emptyList()
        lastQuestion = null
    }

    fun toggleHistory() {
        _state.value = _state.value.copy(historyOpen = !_state.value.historyOpen)
    }

    fun closeHistory() {
        if (_state.value.historyOpen) _state.value = _state.value.copy(historyOpen = false)
    }

    fun send(question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty() || _state.value.busy) return
        lastQuestion = trimmed
        askIfEntitled(trimmed)
    }

    /** Re-asks the last student question after a failure (Retry button). */
    fun retryLast() {
        val question = lastQuestion ?: return
        if (_state.value.busy) return
        askIfEntitled(question)
    }

    /**
     * AI Tutor is Premium. The entitlement check runs before the question is stored or sent, so a
     * free student never sees a request they cannot use — they land on a paywall that names the
     * feature they tapped. The draft is kept when denied, so nothing typed is lost.
     */
    private fun askIfEntitled(question: String) {
        viewModelScope.launch {
            if (!hasAccess(PremiumFeature.AI_TUTOR)) {
                _paywallRequest.value = true
                return@launch
            }
            _state.value = _state.value.copy(draft = "")
            ask(question)
        }
    }

    /** Advisory only; the server re-checks entitlement on every tutor call. */
    private suspend fun hasAccess(feature: PremiumFeature): Boolean {
        val cache = entitlementRepository.localCache()
        val resolved = EntitlementResolver.resolve(cache, timeProvider.now())
        return EntitlementResolver.decideWithPending(resolved, feature, cache.pendingTokens) is AccessDecision.Allowed
    }

    private fun ask(question: String) {
        val subject = _state.value.subject ?: return
        val conversationId = _state.value.conversationId.ifBlank {
            chatStore.newConversationId().also { _state.value = _state.value.copy(conversationId = it) }
        }
        val studentMessage = Message(
            id = "q${timeProvider.now().toEpochMilli()}",
            fromStudent = true,
            text = question,
        )
        _state.value = _state.value.copy(messages = _state.value.messages + studentMessage)
        viewModelScope.launch {
            chatStore.saveStudentTurn(conversationId, subject.id, studentMessage.id, question)
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            val profile = accountStore.profile.first()
            val context = retrieve(question)
            val response = aiClient.answerTutorQuestion(
                TutorRequest(
                    userId = UserId(profile?.uid ?: "local-user"),
                    subjectId = SubjectId(subject.id),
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
                    _state.value = _state.value.copy(
                        messages = _state.value.messages.map { it.copy(isNew = false) } + tutorMessage,
                    )
                    chatStore.saveTutorTurn(
                        conversationId = conversationId,
                        subjectId = subject.id,
                        id = tutorMessage.id,
                        text = answerText,
                        quotes = quotes,
                        unsourced = tutorResponse.answeredWithoutSources,
                    )
                    history = history + TutorTurn(TutorTurn.Role.STUDENT, question) +
                        TutorTurn(TutorTurn.Role.TUTOR, answerText)
                }

                is Outcome.Failure -> {
                    _state.value = _state.value.copy(
                        messages = _state.value.messages + Message(
                            id = "e${timeProvider.now().toEpochMilli()}",
                            fromStudent = false,
                            text = "",
                            failed = true,
                            errorKey = response.error.key,
                        ),
                    )
                }
            }
            _state.value = _state.value.copy(busy = false)
        }
    }

    private fun TutorMessageEntity.toMessage() = Message(
        id = id,
        fromStudent = role == TutorChatStore.ROLE_STUDENT,
        text = text,
        unsourced = isUnsourced,
        sourceQuotes = chatStore.decodeQuotes(citationsJson),
    )

    private fun TutorMessageEntity.toTurn(): TutorTurn? = when (role) {
        TutorChatStore.ROLE_STUDENT -> TutorTurn(TutorTurn.Role.STUDENT, text)
        TutorChatStore.ROLE_TUTOR -> TutorTurn(TutorTurn.Role.TUTOR, text)
        else -> null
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
