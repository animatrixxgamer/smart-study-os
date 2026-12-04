package com.smartstudy.app.ui.quiz

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.core.database.ContentDao
import com.smartstudy.core.database.QuizDao
import com.smartstudy.core.database.QuizHistoryRow
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Every finished quiz run for one subject, newest first.
 *
 * The attempts were already being written by [QuizSessionViewModel]; nothing read them, so a
 * student could take a quiz, close the app and never learn what they scored. This screen is the
 * read side of that table — one row per finished run, with the score and a retake that starts a
 * fresh quiz over the same subject.
 *
 * Reads are wrapped in `runCatching`: a query failure shows the empty state rather than a crash
 * on what is a purely retrospective screen.
 */
@HiltViewModel
class QuizHistoryViewModel @Inject constructor(
    private val quizDao: QuizDao,
    private val contentDao: ContentDao,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val subjectId: String? = savedStateHandle.get<String>("subjectId")

    private val _state = MutableStateFlow<QuizHistoryState>(QuizHistoryState.Loading)
    val state: StateFlow<QuizHistoryState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        val subject = subjectId
        if (subject.isNullOrBlank()) {
            _state.value = QuizHistoryState.Empty
            return
        }
        viewModelScope.launch {
            val subjectName = runCatching { contentDao.subject(subject)?.name }
                .getOrNull()
                .orEmpty()
            val attempts = runCatching { quizDao.completedAttempts(subject, MAX_ATTEMPTS) }
                .getOrDefault(emptyList())
            _state.value = QuizHistoryState.Content(
                subjectName = subjectName,
                attempts = attempts,
            )
        }
    }

    private companion object {
        /** Enough to show a term of practice without paging a list nobody scrolls to the end of. */
        const val MAX_ATTEMPTS = 50
    }
}

sealed interface QuizHistoryState {
    data object Loading : QuizHistoryState

    /** No subject in the route (defensive) — the screen has nothing to list. */
    data object Empty : QuizHistoryState

    /** [attempts] may be empty: the screen says so instead of showing a blank list. */
    data class Content(
        val subjectName: String,
        val attempts: List<QuizHistoryRow>,
    ) : QuizHistoryState
}
