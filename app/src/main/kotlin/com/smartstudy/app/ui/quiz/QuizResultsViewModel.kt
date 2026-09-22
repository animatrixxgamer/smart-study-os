package com.smartstudy.app.ui.quiz

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.repo.MistakeVaultRepository
import com.smartstudy.core.database.QuizDao
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Quiz results state holder.
 *
 * Reads the latest **completed** attempt and drives two actions:
 *  - "Review missed questions" (routing stays with the screen),
 *  - **"Send mistakes to the Vault"** — the ingest point of the Mistake Vault feature: every
 *    wrong answer becomes a due-now SM-2 flashcard that the review queue serves before
 *    anything else.
 */
@HiltViewModel
class QuizResultsViewModel @Inject constructor(
    private val quizDao: QuizDao,
    private val vaultRepository: MistakeVaultRepository,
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
            val missed = quizDao.missedQuestions(attempt.id)
            val total = quizDao.answerCount(attempt.id)
            _state.value = QuizResultsState.Content(
                attemptId = attempt.id,
                scorePercent = attempt.scorePercent?.toInt() ?: 0,
                totalQuestions = total,
                missedQuestionIds = missed.map { it.questionId },
                sentToVault = false,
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
    ) : QuizResultsState

    data class Failed(val retryable: Boolean) : QuizResultsState
}
