package com.smartstudy.app.ui.exam

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.R
import com.smartstudy.app.data.exam.ExamTarget
import com.smartstudy.app.data.exam.ExamTiming
import com.smartstudy.app.data.exam.ExamTimings
import com.smartstudy.app.data.exam.ExamCountdownStore
import com.smartstudy.app.data.exam.MockPaper
import com.smartstudy.app.data.region.RegionSelection
import com.smartstudy.app.data.region.RegionStore
import com.smartstudy.app.data.repo.PastPaper
import com.smartstudy.app.data.repo.PastPaperRepository
import com.smartstudy.app.data.study.StudyMode
import com.smartstudy.app.data.study.StudyModeStore
import com.smartstudy.app.data.subject.Subjects
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.SmartStudyTheme
import android.net.Uri
import java.io.File
import androidx.core.content.FileProvider
import com.smartstudy.app.data.extract.PastPaperTextExtractor
import com.smartstudy.app.ui.theme.enterAnimation
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.QuizDao
import com.smartstudy.core.database.SubjectDueRow
import com.smartstudy.core.database.QuizHistoryRow
import com.smartstudy.core.database.ReviewDao
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Practice hub: quiz / CBT / exam runs, one subject at a time.
 *
 * The Review tab already offers these modes over *everything* that is due. This screen exists
 * for the other question — "I have a Physics paper tomorrow, let me practise Physics" — so the
 * student picks the subject **before** a session starts and never has to fish a card out of a
 * mixed queue.
 *
 * All three modes are now real multiple-choice runs. Exam and CBT additionally copy the real
 * paper's pace: the student's board (from the country they chose) supplies minutes and question
 * count, and the run is timed at that many seconds per question. Whether the board's paper is
 * 180 questions in 2 hours (JAMB) or 98 in 134 minutes (SAT) changes how fast the timer moves,
 * which is exactly the skill an exam rehearsal is for.
 *
 * Past questions are imported, not scraped: a paper the student already has is pasted in and
 * saved as PAST_PAPER material, which exam runs read before general notes.
 */

data class ExamSubjectUi(val id: String, val name: String, val dueCount: Int)

data class ExamUiState(
    val subjects: List<ExamSubjectUi> = emptyList(),
    val selectedSubjectId: String? = null,
    val mode: StudyMode = StudyMode.QUIZ,
    val starting: Boolean = false,
    /** The paper this student actually sits, or the fallback when no country is set. */
    val examTiming: ExamTiming = ExamTimings.FALLBACK,
    /** Board name ("WAEC (SSCE)") or country name; null until the student picks one. */
    val boardName: String? = null,
    /** Past papers already added for the selected subject, newest first. */
    val pastPapers: List<PastPaper> = emptyList(),
    val examCountdown: ExamTarget? = null,
    val pastExamAttempts: List<QuizHistoryRow> = emptyList(),
    /** ISO country code for the offline past-question bank. */
    val selectedCountry: String = "NG",
    /** Available countries in the offline bank. */
    val availableCountries: List<String> = listOf("NG"),
    /** Offline past-question bank exam family for the selected subject. */
    val offlineExam: String = "JAMB",
    /** Available exams for the selected country. */
    val availableExams: List<String> = emptyList(),
    /** Number of offline past questions available for the selected subject + exam. */
    val offlinePastQuestionCount: Int = 0,
    /** Paper years the bank holds for the selected subject and exam, newest first. */
    val offlineYears: List<Int> = emptyList(),
    /** The paper year the student picked, or null for every year. */
    val offlineYear: Int? = null,
    /** JAMB subjects that have questions in the offline bank, offered as mock picks. */
    val mockSubjectOptions: List<String> = emptyList(),
    /** The four subjects the student picked for the mock. */
    val mockSubjectIds: List<String> = emptyList(),
    /** Questions the bank can serve for each picked subject. */
    val mockPerSubject: Map<String, Int> = emptyMap(),
    /** Questions the bank can serve across the picked subjects. */
    val mockAvailable: Int = 0,
    /** Finished JAMB mocks, newest first. Each covers four subjects, so it is not per subject. */
    val mockAttempts: List<QuizHistoryRow> = emptyList(),
) {
    val selectedSubject: ExamSubjectUi?
        get() = subjects.firstOrNull { it.id == selectedSubjectId }

    /** Questions this run will ask: an exam-length paper is trimmed to what one generation can ground. */
    val runQuestions: Int
        get() = if (mode == StudyMode.QUIZ) QUIZ_QUESTIONS else minOf(examTiming.questions, EXAM_QUESTIONS)

    val runMinutes: Int
        get() = if (mode == StudyMode.QUIZ) 0 else examTiming.runMinutes(runQuestions)

    companion object {
        const val QUIZ_QUESTIONS = 8

        /**
         * An exam run is capped well below the real paper: every question must be written from
         * the student's own material by the AI backend, and a 180-question JAMB paper would
         * neither fit the quota nor the context window. The *pace* still comes from the real
         * paper, so the run trains the same time pressure.
         */
        const val EXAM_QUESTIONS = 12
    }
}

/**
 * One-shot signal that the student pressed Start; [token] makes a repeat tap a new event.
 * [mode] travels with it because every mode is a different run.
 */
data class ExamStart(
    val subjectId: String,
    val mode: StudyMode,
    val token: Long,
    /** The board whose paper paces the run, so the session does not re-resolve it. */
    val boardId: String? = null,
    /** Offline quiz materialised from the past-question bank; null for generated runs. */
    val quizId: String? = null,
    val attemptId: String? = null,
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExamViewModel @Inject constructor(
    reviewDao: ReviewDao,
    private val studyModeStore: StudyModeStore,
    regionStore: RegionStore,
    private val pastPaperRepository: PastPaperRepository,
    private val pastQuestionRepository: com.smartstudy.app.data.repo.PastQuestionRepository,
    private val pastQuestionDao: com.smartstudy.core.database.PastQuestionDao,
    timeProvider: TimeProvider,
    private val quizDao: QuizDao,
    private val examCountdownStore: ExamCountdownStore,
) : ViewModel() {

    // Pinned to "now" when the hub opens: the count is a snapshot for choosing a subject, not a
    // live dashboard, so it must not reshuffle under the student's finger mid-tap.
    private val dueCounts = reviewDao
        .observeDueCountsBySubject(timeProvider.now().toEpochMilli())
        .catch { emit(emptyList()) }

    private val selectedSubjectId = MutableStateFlow<String?>(null)
    private val starting = MutableStateFlow(false)
    private val savingPaper = MutableStateFlow(false)
    private val selectedCountry = MutableStateFlow("NG")
    private val offlineExam = MutableStateFlow("JAMB")
    private val offlineCount = MutableStateFlow(0)
    private val offlineYears = MutableStateFlow<List<Int>>(emptyList())
    private val offlineYear = MutableStateFlow<Int?>(null)
    private val availableCountries = MutableStateFlow<List<String>>(emptyList())
    private val availableExams = MutableStateFlow<List<String>>(emptyList())
    private val mockSubjectOptions = MutableStateFlow<List<String>>(emptyList())
    private val mockSubjectIds = MutableStateFlow<List<String>>(emptyList())
    private val mockAvailability = MutableStateFlow<Map<String, Int>>(emptyMap())

    init {
        viewModelScope.launch {
            pastQuestionRepository.seedIfNeeded()
            availableCountries.value = runCatching { pastQuestionDao.countries() }.getOrDefault(listOf("NG"))
            if (availableCountries.value.isEmpty()) availableCountries.value = listOf("NG")
            availableExams.value = runCatching { pastQuestionDao.examsForCountry(selectedCountry.value) }.getOrDefault(emptyList())
            loadMockSubjects()
        }
    }

    /**
     * Each subject the JAMB bank holds becomes a pick, with its real question count as the cap
     * and its actual bank count as what the card may promise.
     */
    private suspend fun loadMockSubjects() {
        val subjects = runCatching {
            pastQuestionDao.observeSubjectsForExam(MockPaper.EXAM).first()
        }.getOrDefault(emptyList())
        mockSubjectOptions.value = subjects
        mockAvailability.value = subjects.associateWith { subject ->
            runCatching {
                pastQuestionRepository.countFor(MockPaper.EXAM, subject)
            }.getOrDefault(0)
        }
        // Open with the student's last mock pick, so a retake rebuilds the same paper.
        val lastPick = runCatching { pastQuestionRepository.latestMockSubjects() }
            .getOrDefault(emptyList())
            .filter { it in subjects }
        val defaults = lastPick.ifEmpty { MockPaper.DEFAULT_SUBJECT_IDS.filter { it in subjects } }
        mockSubjectIds.value = (defaults + subjects.filterNot { it in defaults })
            .take(MockPaper.SUBJECTS_REQUIRED)
    }

    /** Adds a subject to the mock, or removes it; never more than the four JAMB requires. */
    fun toggleMockSubject(subjectId: String) {
        val current = mockSubjectIds.value
        mockSubjectIds.value = when {
            subjectId in current -> current - subjectId
            current.size >= MockPaper.SUBJECTS_REQUIRED -> current
            subjectId in mockSubjectOptions.value -> current + subjectId
            else -> current
        }
    }

    /** Finished mocks are global (they cover four subjects), so they are not filtered here. */
    private val mockAttempts: Flow<List<QuizHistoryRow>> =
        quizDao.observeCompletedMocks(20).catch { emit(emptyList()) }
    val isSavingPaper: StateFlow<Boolean> = savingPaper.asStateFlow()

    private val _startRequest = MutableStateFlow<ExamStart?>(null)
    val startRequest: StateFlow<ExamStart?> = _startRequest.asStateFlow()

    /** Papers follow the selected subject, so switching subject cannot list another's papers. */
    private val pastPapers: Flow<List<PastPaper>> = selectedSubjectId.flatMapLatest { subjectId ->
        if (subjectId == null) {
            flowOf(emptyList())
        } else {
            pastPaperRepository.observe(subjectId)
                .map { materials ->
                    materials.map { PastPaper(it.id, it.title, it.createdAt) }
                }
                .catch { emit(emptyList()) }
        }
    }

    /** Past exam/CBT attempts for the selected subject, newest first. */
    private val pastExamAttempts: Flow<List<QuizHistoryRow>> = selectedSubjectId.flatMapLatest { subjectId ->
        if (subjectId == null) {
            flowOf(emptyList())
        } else {
            quizDao.observeCompletedExamAttempts(subjectId, 20)
                .catch { emit(emptyList()) }
        }
    }

    private val base: Flow<ExamUiState> =
        combine(
            selectedSubjectId,
            studyModeStore.mode,
            dueCounts,
            starting,
            regionStore.selection,
            selectedCountry,
            availableCountries,
            offlineExam,
            availableExams,
            offlineCount,
            mockSubjectOptions,
            mockSubjectIds,
            mockAvailability,
            offlineYears,
            offlineYear,
        ) { arr ->
            val selected = arr[0] as String?
            val mode = arr[1] as StudyMode
            val counts = arr[2] as List<SubjectDueRow>
            val isStarting = arr[3] as Boolean
            val region = arr[4] as RegionSelection?
            val country = arr[5] as String
            val countries = arr[6] as List<String>
            val oExam = arr[7] as String
            val exams = arr[8] as List<String>
            val oCount = arr[9] as Int
            val mockOptions = arr[10] as List<String>
            val mockChosen = arr[11] as List<String>
            val mockAvail = arr[12] as Map<String, Int>
            val oYears = arr[13] as List<Int>
            val oYear = arr[14] as Int?
            ExamUiState(
                subjects = subjectsWith(counts.associate { it.subjectId to it.dueCount }),
                selectedSubjectId = selected,
                mode = mode,
                starting = isStarting,
                examTiming = timingFor(region),
                boardName = region?.board?.name ?: region?.country?.name,
                selectedCountry = country,
                availableCountries = countries,
                offlineExam = oExam,
                availableExams = exams,
                offlinePastQuestionCount = oCount,
                offlineYears = oYears,
                offlineYear = oYear,
                mockSubjectOptions = mockOptions,
                mockSubjectIds = mockChosen,
                mockPerSubject = mockChosen.associateWith { mockAvail[it] ?: 0 },
                mockAvailable = mockChosen.sumOf { mockAvail[it] ?: 0 },
            )
        }

    val state: StateFlow<ExamUiState> =
        combine(
            base,
            examCountdownStore.exam,
            pastPapers,
            pastExamAttempts,
            mockAttempts,
        ) { current, countdown, papers, attempts, mocks ->
            current.copy(
                examCountdown = countdown,
                pastPapers = papers,
                pastExamAttempts = attempts,
                mockAttempts = mocks,
            )
        }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = ExamUiState(subjects = subjectsWith(emptyMap())),
            )

    fun selectCountry(country: String) {
        selectedCountry.value = country
        viewModelScope.launch {
            availableExams.value = runCatching { pastQuestionDao.examsForCountry(country) }.getOrDefault(emptyList())
            val exam = availableExams.value.firstOrNull() ?: offlineExam.value
            offlineExam.value = exam
            offlineYear.value = null
            refreshOfflineYears()
        }
    }

    fun selectExam(exam: String) {
        offlineExam.value = exam
        refreshOfflineYears()
    }

    /** Narrows the offline run to one paper year, or back to every year. */
    fun selectYear(year: Int?) {
        offlineYear.value = year
        refreshOfflineCount()
    }

    private fun refreshOfflineCount() {
        val subject = selectedSubjectId.value ?: return
        viewModelScope.launch {
            offlineCount.value = runCatching {
                pastQuestionRepository.countFor(offlineExam.value, subject, offlineYear.value)
            }.getOrDefault(0)
        }
    }

    /**
     * Reloads the years the bank holds for the exam now chosen, and drops a picked year it no
     * longer has, so the card cannot offer an empty paper.
     */
    private fun refreshOfflineYears() {
        val subject = selectedSubjectId.value ?: return
        viewModelScope.launch {
            val years = runCatching { pastQuestionRepository.yearsFor(offlineExam.value, subject) }
                .getOrDefault(emptyList())
            offlineYears.value = years
            if (offlineYear.value != null && offlineYear.value !in years) offlineYear.value = null
            refreshOfflineCount()
        }
    }

    fun selectSubject(subjectId: String) {
        selectedSubjectId.value = subjectId
        viewModelScope.launch {
            // Map the student's board to an offline bank exam family when possible.
            val exam = when {
                state.value.boardName?.contains("WAEC", ignoreCase = true) == true -> "WAEC"
                state.value.boardName?.contains("NECO", ignoreCase = true) == true -> "NECO"
                else -> offlineExam.value
            }
            if (availableExams.value.contains(exam)) offlineExam.value = exam
            refreshOfflineYears()
        }
    }

    fun setMode(mode: StudyMode) {
        viewModelScope.launch { studyModeStore.setMode(mode) }
    }

    /**
     * Persists the mode first, then asks the route to open the session: the session reads the
     * mode from the same store, so writing it here is what makes the chosen pacing apply.
     */
    fun start() {
        val subject = selectedSubjectId.value ?: return
        if (starting.value) return
        starting.value = true
        viewModelScope.launch {
            val current = state.value
            val mode = current.mode
            studyModeStore.setMode(mode)
            starting.value = false
            _startRequest.value = ExamStart(
                subjectId = subject,
                mode = mode,
                token = System.currentTimeMillis(),
                boardId = current.examTiming.boardId,
            )
        }
    }

    fun startOfflinePractice(count: Int = 8) {
        val subject = selectedSubjectId.value ?: return
        if (starting.value) return
        starting.value = true
        viewModelScope.launch {
            val exam = offlineExam.value
            val result = runCatching {
                pastQuestionRepository.materializeQuiz(subject, exam, count, offlineYear.value)
            }.getOrNull()
            starting.value = false
            if (result == null) return@launch
            val (quizId, attemptId) = result
            studyModeStore.setMode(StudyMode.QUIZ)
            _startRequest.value = ExamStart(
                subjectId = subject,
                mode = StudyMode.QUIZ,
                token = System.currentTimeMillis(),
                boardId = state.value.examTiming.boardId,
                quizId = quizId,
                attemptId = attemptId,
            )
        }
    }

    fun acknowledgeStart() {
        _startRequest.value = null
    }

    /**
     * Starts the JAMB mock over the four subjects the student picked, paced by the real JAMB
     * paper rather than the board picked in Settings.
     */
    fun startMock() {
        startMock(subjects = mockSubjectIds.value)
    }

    /** Starts a mock over [subjects]; a stored retake passes its own list. */
    private fun startMock(subjects: List<String>) {
        if (subjects.size != MockPaper.SUBJECTS_REQUIRED) return
        if (starting.value) return
        starting.value = true
        viewModelScope.launch {
            val result = runCatching { pastQuestionRepository.materializeMock(subjects) }.getOrNull()
            starting.value = false
            if (result == null) return@launch
            val (quizId, attemptId) = result
            _startRequest.value = ExamStart(
                subjectId = MockPaper.SUBJECT_ID,
                // CBT is the closest session mode: timed, answers hidden until submission.
                mode = StudyMode.CBT,
                token = System.currentTimeMillis(),
                boardId = MockPaper.BOARD_ID,
                quizId = quizId,
                attemptId = attemptId,
            )
        }
    }

    /**
     * Restarts the newest mock the moment the hub opens, using the subjects stored on it, so
     * the retake on a finished mock's results screen needs no second tap.
     */
    fun retakeLatestMock() {
        if (starting.value) return
        viewModelScope.launch {
            val stored = runCatching { pastQuestionRepository.latestMockSubjects() }
                .getOrDefault(emptyList())
            // The hub may still be loading its own pick on a cold open; stored subjects win.
            startMock(subjects = stored.ifEmpty { mockSubjectIds.value })
        }
    }

    /**
     * Retakes a past exam attempt, carrying its mode (EXAM/CBT) rather than defaulting to QUIZ.
     */
    fun retake(attempt: QuizHistoryRow) {
        // A mock is not a single-subject exam: rebuild the same four-subject paper at the real
        // JAMB pace instead of dropping the student into one subject's exam.
        if (attempt.mode == "MOCK") {
            viewModelScope.launch {
                val subjects = runCatching {
                    pastQuestionRepository.mockSubjectsFor(attempt.quizId)
                }.getOrDefault(emptyList())
                // Fall back to the card's pick only if the old row predates stored subjects.
                startMock(subjects = subjects.ifEmpty { mockSubjectIds.value })
            }
            return
        }
        val subject = selectedSubjectId.value ?: return
        if (starting.value) return
        starting.value = true
        viewModelScope.launch {
            val mode = StudyMode.entries.firstOrNull { it.name == attempt.mode } ?: StudyMode.EXAM
            studyModeStore.setMode(mode)
            starting.value = false
            _startRequest.value = ExamStart(
                subjectId = subject,
                mode = mode,
                token = System.currentTimeMillis(),
                boardId = state.value.examTiming.boardId,
            )
        }
    }

    /**
     * Stores pasted past questions under the selected subject, tagged with the student's board
     * and the year they typed. The next exam run for this subject will read this paper first.
     */
    fun addPastPaper(year: String, text: String) {
        val subject = state.value.selectedSubject ?: return
        if (savingPaper.value) return
        savingPaper.value = true
        viewModelScope.launch {
            val board = state.value.boardName ?: "Past paper"
            runCatching {
                pastPaperRepository.save(
                    subjectId = subject.id,
                    subjectName = subject.name,
                    boardName = board,
                    year = year,
                    text = text,
                )
            }
            savingPaper.value = false
        }
    }

    /**
     * The app's canonical subject list. "General" is a solver catch-all rather than a paper, so
     * it is only listed once it actually holds cards (a student who never picked a subject
     * would otherwise have no way to reach what they generated). Subjects with cards due float
     * to the top; the rest stay alphabetical so the list is learnable rather than re-ordered by
     * yesterday's activity.
     */
    private fun subjectsWith(dueBySubject: Map<String, Int>): List<ExamSubjectUi> =
        Subjects.ALL
            .filter { it.id != Subjects.GENERAL.id || (dueBySubject[it.id] ?: 0) > 0 }
            .map { ExamSubjectUi(it.id, it.name, dueBySubject[it.id] ?: 0) }
            .sortedWith(compareByDescending<ExamSubjectUi> { it.dueCount }.thenBy { it.name })

    /**
     * The student's own paper if they picked one; otherwise the first board of their country
     * that has a timing row; otherwise the generic objective-paper fallback.
     */
    private fun timingFor(region: RegionSelection?): ExamTiming = when {
        region?.board != null -> ExamTimings.forBoard(region.board.id)
        region != null -> ExamTimings.forCountry(region.country.boards.map { it.id })
        else -> ExamTimings.FALLBACK
    }
}

@Composable
fun ExamRoute(
    onBack: () -> Unit,
    onStart: (subjectId: String, mode: StudyMode, boardId: String, quizId: String?, attemptId: String?) -> Unit,
    onHistory: (subjectId: String) -> Unit,
    onScan: () -> Unit,
    /** True when a finished mock sent the student here to start again at once. */
    retakeMock: Boolean = false,
    viewModel: ExamViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val request by viewModel.startRequest.collectAsStateWithLifecycle()
    val savingPaper by viewModel.isSavingPaper.collectAsStateWithLifecycle()

    // Saved, not recomposed: a return to this tab must not replay the retake it already did.
    var retakeHandled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(retakeMock) {
        if (retakeMock && !retakeHandled) {
            retakeHandled = true
            viewModel.retakeLatestMock()
        }
    }

    // Consume before navigating so a recomposition on return cannot reopen the same session.
    LaunchedEffect(request) {
        request?.let {
            viewModel.acknowledgeStart()
            onStart(it.subjectId, it.mode, it.boardId.orEmpty(), it.quizId, it.attemptId)
        }
    }

    ExamScreen(
        state = state,
        savingPaper = savingPaper,
        onBack = onBack,
        onSelectSubject = viewModel::selectSubject,
        onModeChange = viewModel::setMode,
        onStart = viewModel::start,
        onHistory = {
            state.selectedSubjectId?.let(onHistory)
        },
        onScan = onScan,
        onAddPastPaper = viewModel::addPastPaper,
        onRetake = viewModel::retake,
        onOfflinePractice = viewModel::startOfflinePractice,
        onSelectCountry = viewModel::selectCountry,
        onSelectExam = viewModel::selectExam,
        onSelectYear = viewModel::selectYear,
        onStartMock = viewModel::startMock,
        onToggleMockSubject = viewModel::toggleMockSubject,
    )
}

@Composable
fun ExamScreen(
    state: ExamUiState,
    onBack: () -> Unit,
    onSelectSubject: (String) -> Unit,
    onModeChange: (StudyMode) -> Unit,
    onStart: () -> Unit,
    onHistory: () -> Unit,
    onScan: () -> Unit,
    onAddPastPaper: (year: String, text: String) -> Unit = { _, _ -> },
    onRetake: (QuizHistoryRow) -> Unit = {},
    onOfflinePractice: () -> Unit = {},
    onSelectCountry: (String) -> Unit = {},
    onSelectExam: (String) -> Unit = {},
    onSelectYear: (Int?) -> Unit = {},
    onStartMock: () -> Unit = {},
    onToggleMockSubject: (String) -> Unit = {},
    savingPaper: Boolean = false,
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
                    text = stringResource(R.string.exam_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.exam_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.examCountdown?.let { target ->
                    Text(
                        text = stringResource(R.string.exam_countdown_line) + ": " + target.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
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
            listOf(StudyMode.EXAM, StudyMode.CBT).forEach { candidate ->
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

        // Exam pace is the student's own board's pace, so the numbers are worth showing: 180
        // questions in two hours and 98 in 134 minutes are very different habits.
        if (state.mode != StudyMode.QUIZ) {
            ExamTimingCard(state = state)
        }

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

        PastQuestionsCard(
            state = state,
            saving = savingPaper,
            onAddPastPaper = onAddPastPaper,
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Past questions (offline)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (state.availableCountries.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.availableCountries.forEach { c ->
                            FilterChip(
                                selected = c == state.selectedCountry,
                                onClick = { onSelectCountry(c) },
                                label = { Text(c) },
                            )
                        }
                    }
                }
                if (state.availableExams.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.availableExams.forEach { e ->
                            FilterChip(
                                selected = e == state.offlineExam,
                                onClick = { onSelectExam(e) },
                                label = { Text(e) },
                            )
                        }
                    }
                }
                if (state.offlineYears.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(
                                selected = state.offlineYear == null,
                                onClick = { onSelectYear(null) },
                                label = { Text("All years") },
                            )
                        }
                        items(state.offlineYears) { year ->
                            FilterChip(
                                selected = state.offlineYear == year,
                                onClick = { onSelectYear(year) },
                                label = { Text(year.toString()) },
                            )
                        }
                    }
                }
                Text(
                    text = "${state.offlinePastQuestionCount} questions available for ${state.offlineExam} · ${state.selectedSubject?.name ?: ""}" +
                        (state.offlineYear?.let { " · $it set" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Original practice questions written in the exam style — not the real " +
                        "2019–2024 papers. The year marks the practice set, not a real paper.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Every practice picks a fresh random set and shuffles the options, so a " +
                        "retake is not the same page.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onOfflinePractice,
                    enabled = state.selectedSubjectId != null && state.offlinePastQuestionCount > 0 && !state.starting,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Practice offline")
                }
            }
        }

        MockExamCard(
            state = state,
            onToggleSubject = onToggleMockSubject,
            onStartMock = onStartMock,
        )

        // Past exam/CBT scores for the selected subject, plus every finished JAMB mock (a mock
        // belongs to four subjects, so it is listed once the student opens any subject).
        val pastScores = (state.pastExamAttempts + state.mockAttempts)
            .sortedByDescending { it.completedAt }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.exam_past_scores_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (pastScores.isEmpty()) {
                    Text(
                        text = stringResource(R.string.exam_past_scores_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    pastScores.forEach { attempt ->
                        val completedAt = java.time.Instant.ofEpochMilli(attempt.completedAt)
                            .atZone(java.time.ZoneId.systemDefault())
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                        ) {
                            // Mode badge
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = attempt.mode,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(
                                        R.string.exam_past_score_row,
                                        attempt.scorePercent.toInt(),
                                        attempt.correctAnswers,
                                        attempt.totalQuestions,
                                    ),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = completedAt.format(
                                        java.time.format.DateTimeFormatter.ofLocalizedDate(
                                            java.time.format.FormatStyle.MEDIUM,
                                        ),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { onRetake(attempt) }) {
                                Text(stringResource(R.string.exam_retake))
                            }
                        }
                    }
                }
            }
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
                    text = stringResource(R.string.exam_sources_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.exam_sources_body),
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

/**
 * The JAMB mock card. The student picks the four subjects; the card quotes the real JAMB paper
 * (60 English, 40 each other subject, 40 seconds a question) and states only the number of
 * questions the offline bank can actually serve.
 */
@Composable
private fun MockExamCard(
    state: ExamUiState,
    onToggleSubject: (String) -> Unit,
    onStartMock: () -> Unit,
) {
    val timing = MockPaper.timing
    val pickedAll = state.mockSubjectIds.size == MockPaper.SUBJECTS_REQUIRED
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "JAMB mock exam",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Pick your four subjects. The real paper asks 60 questions in Use of " +
                    "English and 40 in each other subject (180 in 2 hours).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (state.mockSubjectOptions.isEmpty()) {
                Text(
                    text = "No JAMB subjects in the offline bank yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                // Two chips a row, matching the date picker's narrow-phone layout.
                state.mockSubjectOptions.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { subjectId ->
                            val picked = subjectId in state.mockSubjectIds
                            FilterChip(
                                selected = picked,
                                enabled = picked || !pickedAll,
                                onClick = { onToggleSubject(subjectId) },
                                label = { Text(Subjects.byId(subjectId).name) },
                            )
                        }
                    }
                }
                Text(
                    text = "${state.mockSubjectIds.size} of " +
                        "${MockPaper.SUBJECTS_REQUIRED} subjects picked.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (state.mockPerSubject.isNotEmpty()) {
                Text(
                    text = state.mockPerSubject.entries.joinToString(" · ") { (subjectId, count) ->
                        "${Subjects.byId(subjectId).name} $count"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "${state.mockAvailable} questions available in your offline bank, " +
                    "at the real JAMB pace (${timing.secondsPerQuestion}s a question) — " +
                    "about ${MockPaper.minutes(state.mockAvailable)} minutes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Button(
                onClick = onStartMock,
                enabled = pickedAll && state.mockAvailable > 0 && !state.starting,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Start JAMB mock")
            }
        }
    }
}

/** The student's real paper: how long it gives, how many questions, and what this run copies. */
@Composable
private fun ExamTimingCard(state: ExamUiState) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .enterAnimation(2),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.practice_timing_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = state.boardName?.let { "$it · ${state.examTiming.paper}" }
                    ?: state.examTiming.paper,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(
                    R.string.practice_timing_detail,
                    state.examTiming.questions,
                    state.examTiming.minutes,
                    state.examTiming.secondsPerQuestion,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(
                    R.string.practice_timing_run,
                    state.runQuestions,
                    state.runMinutes,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = state.examTiming.source,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Past questions, imported by the student.
 *
 * Papers are copyrighted and board-specific, so the app does not fetch them. Pasting a paper the
 * student already has is both the legal route and the more useful one: the questions are then
 * grounded in the exact paper they will sit.
 */
@Composable
private fun PastQuestionsCard(
    state: ExamUiState,
    saving: Boolean,
    onAddPastPaper: (year: String, text: String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var year by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    val hasSubject = state.selectedSubjectId != null
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            importing = true
            scope.launch {
                try {
                    text = PastPaperTextExtractor.fromImage(context, uri)
                    if (text.isNotBlank()) expanded = true
                } finally {
                    importing = false
                }
            }
        }
    }
    val pdfPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            importing = true
            scope.launch {
                try {
                    text = PastPaperTextExtractor.fromPdf(context, uri)
                    if (text.isNotBlank()) expanded = true
                } finally {
                    importing = false
                }
            }
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val uri = cameraUri
        if (success && uri != null) {
            importing = true
            scope.launch {
                try {
                    text = PastPaperTextExtractor.fromImage(context, uri)
                    if (text.isNotBlank()) expanded = true
                } finally {
                    importing = false
                }
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.practice_past_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.practice_past_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (state.pastPapers.isEmpty()) {
                Text(
                    text = stringResource(R.string.practice_past_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                state.pastPapers.forEach { paper ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = paper.title,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (importing) {
                androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(20.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    enabled = hasSubject && !importing,
                ) {
                    Text("From photo")
                }
                TextButton(
                    onClick = { pdfPicker.launch("application/pdf") },
                    enabled = hasSubject && !importing,
                ) {
                    Text("From PDF")
                }
                TextButton(
                    onClick = {
                        val dir = File(context.cacheDir, "captured").apply { mkdirs() }
                        val file = File(dir, "past_paper_${System.currentTimeMillis()}.jpg")
                        val uri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            file,
                        )
                        cameraUri = uri
                        cameraLauncher.launch(uri)
                    },
                    enabled = hasSubject && !importing,
                ) {
                    Text("Take photo")
                }
            }
            if (!expanded) {
                TextButton(
                    onClick = { expanded = true },
                    enabled = hasSubject,
                ) {
                    Text(stringResource(R.string.practice_past_add))
                }
            } else {
                OutlinedTextField(
                    value = year,
                    onValueChange = { year = it },
                    label = { Text(stringResource(R.string.practice_past_year)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.practice_past_text)) },
                    minLines = 5,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.practice_past_min),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onAddPastPaper(year, text)
                            year = ""
                            text = ""
                            expanded = false
                        },
                        enabled = !saving && text.trim().length >= 120,
                    ) {
                        Text(
                            stringResource(
                                if (saving) R.string.practice_past_saving else R.string.practice_past_save,
                            ),
                        )
                    }
                    TextButton(onClick = { expanded = false }) {
                        Text(stringResource(R.string.practice_past_cancel))
                    }
                }
            }
        }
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
private fun ExamPreview() {
    SmartStudyTheme {
        ExamScreen(
            state = ExamUiState(
                subjects = listOf(
                    ExamSubjectUi("biology", "Biology", 24),
                    ExamSubjectUi("physics", "Physics", 6),
                    ExamSubjectUi("chemistry", "Chemistry", 0),
                ),
                selectedSubjectId = "biology",
                mode = StudyMode.CBT,
                boardName = "JAMB (UTME)",
                examTiming = ExamTimings.forBoard("jamb"),
                pastPapers = listOf(PastPaper("p1", "JAMB (UTME) · Biology · 2023", 0L)),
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
