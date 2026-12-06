package com.smartstudy.app.ui.quiz

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.repo.MistakeVaultRepository
import com.smartstudy.core.database.ClaimOwner
import com.smartstudy.core.database.GeneratedContentDao
import com.smartstudy.core.database.QuizDao
import com.smartstudy.core.model.QuizOption
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Quiz results state holder.
 *
 * Reads the latest **completed** attempt and drives two actions:
 *  - "Review missed questions" (routing stays with the screen),
 *  - **"Send mistakes to the Vault"** — the ingest point of the Mistake Vault feature: every
 *    wrong answer becomes a due-now SM-2 flashcard that the review queue serves before
 *    anything else.
 *
 * It also assembles the per-question breakdown. Exam and CBT runs deliberately reveal nothing
 * while the clock is running, so this screen is the *only* place their correct options and
 * explanations ever appear; the quiz screen's own reveal is not available to them.
 *
 * The stem and explanation are not columns on `quiz_questions` — they live in
 * `generated_claims` under [ClaimOwner.QUIZ_STEM] / [ClaimOwner.QUIZ_EXPLANATION], written when
 * the run was generated. Both are read here rather than denormalised onto the question row, so
 * there is still exactly one copy of the text.
 */
@HiltViewModel
class QuizResultsViewModel @Inject constructor(
    private val quizDao: QuizDao,
    private val vaultRepository: MistakeVaultRepository,
    private val generatedContentDao: GeneratedContentDao,
) : ViewModel() {

    private val _state = MutableStateFlow<QuizResultsState>(QuizResultsState.Loading)
    val state: StateFlow<QuizResultsState> = _state.asStateFlow()

    /** Set once the missed answers have been converted into vault cards. */
    private val _vaultResult = MutableStateFlow<Int?>(null)
    val vaultResult: StateFlow<Int?> = _vaultResult.asStateFlow()

    fun load() {
        viewModelScope.launch {
            val attempt = quizDao.latestAttempt()
            if (attempt == null || attempt.completedAt == null) {
                _state.value = QuizResultsState.Empty
                return@launch
            }
            val rows = quizDao.attemptQuestions(attempt.id)
            val items = rows.map { row ->
                QuizResultItem(
                    questionId = row.questionId,
                    stem = claimText(ClaimOwner.QUIZ_STEM, row.questionId),
                    options = decodeOptions(row.options),
                    selectedOptionId = row.selectedOptionId,
                    correctOptionId = row.correctOptionId,
                    explanation = claimText(ClaimOwner.QUIZ_EXPLANATION, row.questionId),
                )
            }
            // Answer-wrong plus never-answered: a timed run that hit zero still has misses to
            // review and to send to the Vault.
            val missed = quizDao.missedOrUnansweredQuestions(attempt.id)
            _state.value = QuizResultsState.Content(
                attemptId = attempt.id,
                scorePercent = attempt.scorePercent?.toInt() ?: 0,
                // The paper's own size, not the number of answer rows: an exam that timed out
                // still has questions on it, and the score already counts them as missed.
                totalQuestions = if (items.isEmpty()) quizDao.answerCount(attempt.id) else items.size,
                missedQuestionIds = missed.map { it.questionId },
                sentToVault = false,
                items = items,
            )
        }
    }

    fun sendMissesToVault() {
        val current = _state.value as? QuizResultsState.Content ?: return
        if (current.missedQuestionIds.isEmpty()) return
        viewModelScope.launch {
            val created = vaultRepository.ingestWrongAnswers(current.attemptId)
            _vaultResult.value = created
            _state.value = current.copy(sentToVault = true)
        }
    }

    private suspend fun claimText(owner: ClaimOwner, ownerId: String): String =
        generatedContentDao.claimsFor(owner, ownerId).firstOrNull()?.text.orEmpty()

    /** Options are stored as a JSON array of `{id,text}`; only the results screen parses them here. */
    private fun decodeOptions(json: String): List<QuizOption> = runCatching {
        Json.decodeFromString<List<StoredResultOption>>(json)
            .map { QuizOption(it.id, it.text) }
    }.getOrDefault(emptyList())
}

/** One question as the breakdown renders it. */
data class QuizResultItem(
    val questionId: String,
    /** Blank on older attempts persisted before the stem claim existed. */
    val stem: String,
    val options: List<QuizOption>,
    val selectedOptionId: String?,
    val correctOptionId: String,
    val explanation: String,
) {
    /** A timed run can close with questions still unanswered. */
    val answered: Boolean get() = selectedOptionId != null

    val correct: Boolean get() = selectedOptionId != null && selectedOptionId == correctOptionId
}

/** Results-screen states; `Content.sentToVault` flips the CTA into a confirmation. */
sealed interface QuizResultsState {
    data object Loading : QuizResultsState

    /** No completed attempt yet (fresh install, or the student backed out mid-quiz). */
    data object Empty : QuizResultsState

    data class Content(
        val attemptId: String,
        val scorePercent: Int,
        val totalQuestions: Int,
        val missedQuestionIds: List<String>,
        val sentToVault: Boolean,
        /** Every question of the attempt, in the order it was sat; empty for older attempts. */
        val items: List<QuizResultItem> = emptyList(),
    ) : QuizResultsState

    data class Failed(val retryable: Boolean) : QuizResultsState
}

/** Local mirror of the stored option shape, for decoding only. */
@Serializable
private data class StoredResultOption(val id: String, val text: String)
