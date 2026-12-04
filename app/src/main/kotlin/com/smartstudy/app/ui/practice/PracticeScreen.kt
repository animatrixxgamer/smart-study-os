package com.smartstudy.app.ui.practice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.R
import com.smartstudy.app.data.study.StudyMode
import com.smartstudy.app.data.study.StudyModeStore
import com.smartstudy.app.data.subject.Subjects
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.SmartStudyTheme
import com.smartstudy.app.ui.theme.enterAnimation
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.ReviewDao
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Practice hub: quiz / CBT / exam runs, one subject at a time.
 *
 * The Review tab already offers these four modes over *everything* that is due. This screen
 * exists for the other question — "I have a Physics paper tomorrow, let me practise Physics" —
 * so the student picks the subject **before** a session starts and never has to fish a card out
 * of a mixed queue. Both entry points run the same scheduler and the same card set; only the
 * filter differs, so practising here cannot change what is due tomorrow.
 */

data class PracticeSubjectUi(val id: String, val name: String, val dueCount: Int)

data class PracticeUiState(
    val subjects: List<PracticeSubjectUi> = emptyList(),
    val selectedSubjectId: String? = null,
    val mode: StudyMode = StudyMode.QUIZ,
    val starting: Boolean = false,
) {
    val selectedSubject: PracticeSubjectUi?
        get() = subjects.firstOrNull { it.id == selectedSubjectId }
}

/**
 * One-shot signal that the student pressed Start; [token] makes a repeat tap a new event.
 * [mode] travels with it because Quiz is a real multiple-choice run, not a flashcard session.
 */
data class PracticeStart(val subjectId: String, val mode: StudyMode, val token: Long)

@HiltViewModel
class PracticeViewModel @Inject constructor(
    reviewDao: ReviewDao,
    private val studyModeStore: StudyModeStore,
    timeProvider: TimeProvider,
) : ViewModel() {

    // Pinned to "now" when the hub opens: the count is a snapshot for choosing a subject, not a
    // live dashboard, so it must not reshuffle under the student's finger mid-tap.
    private val dueCounts = reviewDao
        .observeDueCountsBySubject(timeProvider.now().toEpochMilli())
        .catch { emit(emptyList()) }

    private val selectedSubjectId = MutableStateFlow<String?>(null)
    private val starting = MutableStateFlow(false)
    private val _startRequest = MutableStateFlow<PracticeStart?>(null)
    val startRequest: StateFlow<PracticeStart?> = _startRequest.asStateFlow()

    val state: StateFlow<PracticeUiState> =
        combine(selectedSubjectId, studyModeStore.mode, dueCounts, starting) { selected, mode, counts, isStarting ->
            PracticeUiState(
                subjects = subjectsWith(counts.associate { it.subjectId to it.dueCount }),
                selectedSubjectId = selected,
                mode = mode,
                starting = isStarting,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = PracticeUiState(subjects = subjectsWith(emptyMap())),
        )

    fun selectSubject(subjectId: String) {
        selectedSubjectId.value = subjectId
    }

    fun setMode(mode: StudyMode) {
        viewModelScope.launch { studyModeStore.setMode(mode) }
    }

    /**
     * Persists the mode first, then asks the route to open the session: the Review screen reads
     * the mode from the same store, so writing it here is what makes the chosen pacing apply.
     */
    fun start() {
        val subject = selectedSubjectId.value ?: return
        if (starting.value) return
        starting.value = true
        viewModelScope.launch {
            val mode = state.value.mode
            studyModeStore.setMode(mode)
            starting.value = false
            _startRequest.value = PracticeStart(subject, mode, System.currentTimeMillis())
        }
    }

    fun acknowledgeStart() {
        _startRequest.value = null
    }

    /**
     * The app's canonical subject list. "General" is a solver catch-all rather than a paper, so
     * it is only listed once it actually holds cards (a student who never picked a subject
     * would otherwise have no way to reach what they generated). Subjects with cards due float
     * to the top; the rest stay alphabetical so the list is learnable rather than re-ordered by
     * yesterday's activity.
     */
    private fun subjectsWith(dueBySubject: Map<String, Int>): List<PracticeSubjectUi> =
        Subjects.ALL
            .filter { it.id != Subjects.GENERAL.id || (dueBySubject[it.id] ?: 0) > 0 }
            .map { PracticeSubjectUi(it.id, it.name, dueBySubject[it.id] ?: 0) }
            .sortedWith(compareByDescending<PracticeSubjectUi> { it.dueCount }.thenBy { it.name })
}

@Composable
fun PracticeRoute(
    onBack: () -> Unit,
    onStart: (subjectId: String, mode: StudyMode) -> Unit,
    onHistory: (subjectId: String) -> Unit,
    onScan: () -> Unit,
    viewModel: PracticeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val request by viewModel.startRequest.collectAsStateWithLifecycle()

    // Consume before navigating so a recomposition on return cannot reopen the same session.
    LaunchedEffect(request) {
        request?.let {
            viewModel.acknowledgeStart()
            onStart(it.subjectId, it.mode)
        }
    }

    PracticeScreen(
        state = state,
        onBack = onBack,
        onSelectSubject = viewModel::selectSubject,
        onModeChange = viewModel::setMode,
        onStart = viewModel::start,
        onHistory = {
            state.selectedSubjectId?.let(onHistory)
        },
        onScan = onScan,
    )
}

@Composable
fun PracticeScreen(
    state: PracticeUiState,
    onBack: () -> Unit,
    onSelectSubject: (String) -> Unit,
    onModeChange: (StudyMode) -> Unit,
    onStart: () -> Unit,
    onHistory: () -> Unit,
    onScan: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                )
            }
            Column {
                Text(
                    text = stringResource(R.string.practice_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.practice_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Mode first: it is the decision that changes how the session feels, and it applies to
        // whichever subject is picked below.
        Text(
            text = stringResource(R.string.practice_mode_label),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.enterAnimation(0),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(StudyMode.QUIZ, StudyMode.EXAM, StudyMode.CBT).forEach { candidate ->
                FilterChip(
                    selected = candidate == state.mode,
                    onClick = { onModeChange(candidate) },
                    label = { Text(stringResource(candidate.labelRes())) },
                )
            }
        }
        Text(
            text = stringResource(state.mode.bodyRes()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.enterAnimation(1),
        )

        Text(
            text = stringResource(R.string.practice_subject_label),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(top = 6.dp)
                .enterAnimation(2),
        )

        state.subjects.forEach { subject ->
            val selected = subject.id == state.selectedSubjectId
            Card(
                onClick = { onSelectSubject(subject.id) },
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = subject.name,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = if (subject.dueCount > 0) {
                                stringResource(R.string.practice_subject_due, subject.dueCount)
                            } else {
                                stringResource(R.string.practice_subject_none)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (selected) {
                        Icon(
                            Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        GradientButton(
            text = stringResource(R.string.practice_start),
            icon = Icons.Outlined.Timer,
            onClick = onStart,
            enabled = state.selectedSubjectId != null && !state.starting,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        )
        if (state.selectedSubjectId == null) {
            Text(
                text = stringResource(R.string.practice_start_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Past runs are stored per subject, so the list is scoped to whatever is selected —
        // a retake from here starts a fresh quiz over the same material.
        TextButton(
            onClick = onHistory,
            enabled = state.selectedSubjectId != null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                Icons.Outlined.History,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.practice_history))
        }

        // Honesty about supply: a student who has not scanned anything sees why the list is
        // quiet, with the one action that fills it, instead of an unexplained all-zero screen.
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.practice_sources_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.practice_sources_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        Icons.Outlined.PhotoCamera,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.practice_scan_cta),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClick = onScan),
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))
    }
}

private fun StudyMode.labelRes(): Int = when (this) {
    StudyMode.QUIZ -> R.string.review_mode_quiz
    StudyMode.READING -> R.string.review_mode_reading
    StudyMode.EXAM -> R.string.review_mode_exam
    StudyMode.CBT -> R.string.review_mode_cbt
}

private fun StudyMode.bodyRes(): Int = when (this) {
    StudyMode.EXAM -> R.string.practice_mode_exam_body
    StudyMode.CBT -> R.string.practice_mode_cbt_body
    else -> R.string.practice_mode_quiz_body
}

@Preview(showBackground = true)
@Composable
private fun PracticePreview() {
    SmartStudyTheme {
        PracticeScreen(
            state = PracticeUiState(
                subjects = listOf(
                    PracticeSubjectUi("biology", "Biology", 24),
                    PracticeSubjectUi("physics", "Physics", 6),
                    PracticeSubjectUi("chemistry", "Chemistry", 0),
                ),
                selectedSubjectId = "biology",
                mode = StudyMode.CBT,
            ),
            onBack = {},
            onSelectSubject = {},
            onModeChange = {},
            onStart = {},
            onHistory = {},
            onScan = {},
        )
    }
}
