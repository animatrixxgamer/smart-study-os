package com.smartstudy.app.ui.tutor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.auth.AccountStore
import com.smartstudy.core.ai.AiClient
import com.smartstudy.core.ai.TutorRequest
import com.smartstudy.core.ai.TutorTurn
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.TimeProvider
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
 * Retrieval happens **server-side** (the client sends only question + recent history), and the
 * server answers every question against the student's own material. When retrieval found
 * nothing usable the response says so ([TutorResponse.answeredWithoutSources]) and the screen
 * labels the answer honestly instead of pretending it came from the notes.
 */
@HiltViewModel
class TutorViewModel @Inject constructor(
    private val aiClient: AiClient,
    private val timeProvider: TimeProvider,
    private val accountStore: AccountStore,
) : ViewModel() {

    data class Message(
        val id: String,
        val fromStudent: Boolean,
        val text: String,
        /** Server retrieval found nothing: display the general-knowledge banner. */
        val unsourced: Boolean = false,
        /** Verbatim quotes from the student's material backing this answer. */
        val sourceQuotes: List<String> = emptyList(),
        val failed: Boolean = false,
    )

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Last N turns only — the server re-budgets context per question. */
    private var history: List<TutorTurn> = emptyList()

    fun send(question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty() || _busy.value) return
        val studentMessage = Message(id = "q${timeProvider.now().toEpochMilli()}", fromStudent = true, text = trimmed)
        _messages.value = _messages.value + studentMessage
        viewModelScope.launch {
            _busy.value = true
            val profile = accountStore.profile.first()
            val response = aiClient.answerTutorQuestion(
                TutorRequest(
                    userId = UserId(profile?.uid ?: "local-user"),
                    subjectId = SubjectId("default-subject"),
                    // Server-side retrieval; the client never picks chunks, so it cannot steer
                    // which sources get cited.
                    context = emptyList(),
                    question = trimmed,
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
                    _messages.value = _messages.value + Message(
                        id = "a${timeProvider.now().toEpochMilli()}",
                        fromStudent = false,
                        text = answerText,
                        unsourced = tutorResponse.answeredWithoutSources,
                        sourceQuotes = quotes,
                    )
                    history = history + TutorTurn(TutorTurn.Role.STUDENT, trimmed) +
                        TutorTurn(TutorTurn.Role.TUTOR, answerText)
                }

                is Outcome.Failure -> {
                    _messages.value = _messages.value + Message(
                        id = "e${timeProvider.now().toEpochMilli()}",
                        fromStudent = false,
                        text = "",
                        failed = true,
                    )
                }
            }
            _busy.value = false
        }
    }

    private companion object {
        const val MAX_HISTORY_TURNS = 6
        const val MAX_SHOWN_QUOTES = 3
    }
}
