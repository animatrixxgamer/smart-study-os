package com.smartstudy.app.ui.quiz

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.data.exam.ExamTiming
import com.smartstudy.app.data.exam.ExamTimings
import com.smartstudy.app.data.quota.GenerationQuotaGate
import com.smartstudy.app.data.quota.QuotaAcquisition
import com.smartstudy.app.data.study.StudyMode
import com.smartstudy.core.ai.QuizGenerationPipeline
import com.smartstudy.core.ai.QuizGenerationRequest
import com.smartstudy.core.common.Outcome
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.database.ClaimOwner
import com.smartstudy.core.database.ContentDao
import com.smartstudy.core.database.GeneratedClaimEntity
import com.smartstudy.core.database.GeneratedContentDao
import com.smartstudy.core.database.QuizAnswerEntity
import com.smartstudy.core.database.QuizAttemptEntity
import com.smartstudy.core.database.QuizDao
import com.smartstudy.core.database.QuizEntity
import com.smartstudy.core.database.QuizQuestionEntity
import com.smartstudy.core.entitlement.EntitlementRepository
import com.smartstudy.core.entitlement.ResolvedEntitlement
import com.smartstudy.core.model.ChunkId
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.PremiumFeature
import com.smartstudy.core.model.QuizId
import com.smartstudy.core.model.QuizOption
import com.smartstudy.core.model.RequestIds
import com.smartstudy.core.model.SourceChunk
import com.smartstudy.core.model.UserId
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One multiple-choice run over a subject: a short quiz, a timed exam, or a CBT.
 *
 * The pipeline already existed ([QuizGenerationPipeline]) but nothing called it, so generated
 * quizzes were invisible. This is the missing half of that feature:
 *
 *  1. **Generate** from the subject's newest material — real source text, so the grounding check
 *     has something to verify against instead of quizzing invented facts. Exam and CBT runs read
 *     the student's imported past papers first, so "practise the 2023 paper" really does start
 *     from that paper.
 *  2. **Persist before showing** the first question. The Mistake Vault reads the quiz, its
 *     questions and the stem claim by id, so an unpersisted quiz would produce a results screen
 *     that silently vaults nothing.
 *  3. **Grade on tap** for a quiz; **answer and move on** for an exam, where the correct option
 *     and the explanation stay hidden until the run ends.
 *  4. **Complete the attempt** as one transaction, then hand the finished run to the existing
 *     results screen — which is also where "Send mistakes to the Vault" lives.
 *
 * Timing comes from the student's real paper ([ExamTiming]): a JAMB run moves at 40 seconds a
 * question, a WAEC or GCSE run at roughly 1–1.5 minutes, a SAT run at 82 seconds. The number of
 * questions is capped ([MAX_EXAM_QUESTIONS]) because every one is written from the student's own
 * material, but the *pace* is the board's, so the run trains the same time pressure. When the
 * clock reaches zero the attempt is closed with whatever has been answered — like the real thing.
 *
 * Generation itself is not free: it goes through [GenerationQuotaGate], the same reserve →
 * `/v1/usage/scan` → release path the Solver uses, so a run costs the same daily allowance as a
 * solve. A denied run shows the reset time instead of generating; a run that produced nothing
 * usable releases its reservation so a provider outage never costs a scan.
 */
@HiltViewModel
class QuizSessionViewModel @Inject constructor(
    private val quizPipeline: QuizGenerationPipeline,
    private val quizDao: QuizDao,
    private val contentDao: ContentDao,
    private val generatedContentDao: GeneratedContentDao,
    private val quotaGate: GenerationQuotaGate,
    private val entitlementRepository: EntitlementRepository,
    private val     timeProvider: TimeProvider,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    /** Seeded free, so a cold start can never grant unlimited generations. */
    private var entitlement: ResolvedEntitlement = ResolvedEntitlement.free(LOCAL_USER)

    /** Also the retake token: the same subject is re-run, not the same questions replayed. */
    private val subjectId: String? = savedStateHandle.get<String>("subjectId")

    /** Offline past-question quiz materialised from the bank; when set, skip generation. */
    private val offlineQuizId: String? = savedStateHandle.get<String>("quizId")?.takeIf { it.isNotBlank() }
    private val offlineAttemptId: String? = savedStateHandle.get<String>("attemptId")?.takeIf { it.isNotBlank() }

    /** QUIZ (practice), EXAM (timed, answers hidden) or CBT (timed, computer-based pace). */
    private val mode: StudyMode = parseMode(savedStateHandle.get<String>("mode"))

    /** The board's real paper, or the generic fallback when the student has no country set. */
    private val timing: ExamTiming = ExamTimings.forBoard(savedStateHandle.get<String>("board"))

    private val isExam: Boolean = mode != StudyMode.QUIZ

    private val _state = MutableStateFlow<QuizSessionState>(QuizSessionState.Generating)
    val state: StateFlow<QuizSessionState> = _state.asStateFlow()

    /** The attempt being graded; needed by [answer] and [next] after the screen recomposes. */
    private var attemptId: String? = null
    private var questionShownAt: Long = 0L

    /** Guards re-entry: the initial state is already [QuizSessionState.Generating]. */
    private var generating = false

    /** The exam clock; cancelled on finish so a tick cannot complete the attempt twice. */
    private var timerJob: Job? = null
    private var warnedFive: Boolean = false
    private var warnedOne: Boolean = false

    init {
        // Buying Premium while blocked must start the run the student just paid for, not leave
        // them on the "that's all for today" screen.
        viewModelScope.launch {
            entitlementRepository.observe().collect { resolved ->
                entitlement = resolved
                if (resolved.has(PremiumFeature.UNLIMITED_SCANS) &&
                    _state.value is QuizSessionState.QuotaBlocked
                ) {
                    start()
                }
            }
        }
        start()
    }

    /** Generates a fresh run for the subject. Called on entry and by the error retry button. */
    fun start() {
        val subject = subjectId
        if (subject.isNullOrBlank()) {
            _state.value = QuizSessionState.Failed(emptySubject = true)
            return
        }
        // Offline past-question run: load a materialised quiz instead of generating.
        if (!offlineQuizId.isNullOrBlank()) {
            startOffline()
            return
        }
        // Resume an interrupted run if one was saved for this subject/mode.
        val savedJson = savedStateHandle.get<String>(PROGRESS_KEY)
        if (!savedJson.isNullOrBlank()) {
            val restored = runCatching { Json.decodeFromString<SavedProgress>(savedJson) }.getOrNull()
            if (restored != null && restored.subjectId == subject && restored.mode.equals(mode.name, ignoreCase = true)) {
                restoreProgress(restored)
                return
            }
        }
        if (generating) return
        generating = true
        _state.value = QuizSessionState.Generating
        viewModelScope.launch {
            val generalChunks = runCatching { contentDao.chunksForSubject(subject, MAX_CHUNKS) }
                .getOrDefault(emptyList())
            // Exam/CBT first look for a paper the student imported themselves.
            val pastPaperChunks = if (isExam) {
                runCatching { contentDao.pastPaperChunksForSubject(subject, MAX_CHUNKS) }
                    .getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val chunks = pastPaperChunks.ifEmpty { generalChunks }
            // One material per run: source chunks from two documents would let the model blend
            // them into questions that quote neither page.
            val materialId = chunks.firstOrNull()?.materialId
            val materialChunks = chunks.filter { it.materialId == materialId }
            if (materialId == null || materialChunks.isEmpty()) {
                generating = false
                _state.value = QuizSessionState.Failed(emptySubject = true)
                return@launch
            }

            // Spend the scan before the model runs — the same allowance as a Solver solve.
            val acquisition = when (
                val decision = quotaGate.acquire(entitlement, RequestIds.new("quiz"))
            ) {
                is QuotaAcquisition.Denied -> {
                    generating = false
                    _state.value = QuizSessionState.QuotaBlocked(
                        resetsAtEpochMillis = decision.resetsAtEpochMillis,
                        limit = decision.limit,
                    )
                    return@launch
                }

                is QuotaAcquisition.Acquired -> decision
            }

            val quizId = QuizId(RequestIds.new("quiz").value)
            val candidates = materialChunks.map { chunk ->
                SourceChunk(
                    id = ChunkId(chunk.id),
                    materialId = MaterialId(chunk.materialId),
                    userId = LOCAL_USER,
                    ordinal = chunk.ordinal,
                    text = chunk.text,
                    page = chunk.page,
                    charStart = chunk.charStart,
                    charEnd = chunk.charEnd,
                    tokenEstimate = chunk.tokenEstimate,
                ) to 1.0
            }

            val outcome = quizPipeline.generate(
                QuizGenerationPipeline.Request(
                    userId = LOCAL_USER,
                    subjectId = com.smartstudy.core.model.SubjectId(subject),
                    materialId = MaterialId(materialId),
                    quizId = quizId,
                    languageTag = java.util.Locale.getDefault().toLanguageTag(),
                    requestedQuestionCount = requestedQuestions(),
                    difficulty = QuizGenerationRequest.Difficulty.MIXED,
                    candidates = candidates,
                ),
            )

            val quiz = (outcome as? Outcome.Success)?.value
            if (quiz == null || quiz.questions.isEmpty()) {
                // Nothing usable came back: give the scan back rather than charging for an
                // error the student had no part in.
                quotaGate.release(acquisition)
                generating = false
                _state.value = QuizSessionState.Failed(emptySubject = false)
                return@launch
            }

            val persisted = runCatching { persist(quiz, subject, materialId) }.isSuccess
            if (!persisted) {
                // Showing questions whose rows never landed would make the results screen (and
                // the Vault ingest behind it) a dead end.
                quotaGate.release(acquisition)
                generating = false
                _state.value = QuizSessionState.Failed(emptySubject = false)
                return@launch
            }

            val now = timeProvider.now().toEpochMilli()
            questionShownAt = now
            generating = false
            // Real pace, adapted to how many questions the generator could ground.
            val totalSeconds = if (isExam) {
                timing.secondsPerQuestion * quiz.questions.size
            } else {
                0
            }
            val deadline = if (isExam && totalSeconds > 0) now + totalSeconds * 1_000L else 0L
            _state.value = QuizSessionState.Playing(
                questions = quiz.questions.map { question ->
                    QuizQuestionUi(
                        id = question.id.value,
                        stem = question.stem.plainText,
                        options = question.options,
                        correctOptionId = question.correctOptionId,
                        explanation = question.explanation.plainText,
                    )
                },
                isExam = isExam,
                paperLabel = if (isExam) timing.paper else null,
                totalSeconds = totalSeconds,
                remainingSeconds = totalSeconds,
                deadlineEpochMillis = deadline,
            )
            warnedFive = false
            warnedOne = false
            saveProgress()
            if (isExam) startClock(deadline)
        }
    }

    private fun startOffline() {
        val subject = subjectId ?: return
        if (generating) return
        generating = true
        _state.value = QuizSessionState.Generating
        viewModelScope.launch {
            val qid = offlineQuizId ?: return@launch
            val qs = runCatching { quizDao.questionsFor(qid) }.getOrDefault(emptyList())
            if (qs.isEmpty()) {
                generating = false
                _state.value = QuizSessionState.Failed(emptySubject = false)
                return@launch
            }
            var aid = offlineAttemptId
            if (aid.isNullOrBlank()) {
                aid = com.smartstudy.core.model.RequestIds.new("attempt").value
                runCatching {
                    quizDao.insertAttempt(
                        QuizAttemptEntity(
                            id = aid,
                            quizId = qid,
                            subjectId = subject,
                            startedAt = timeProvider.now().toEpochMilli(),
                            mode = StudyMode.QUIZ.name,
                        ),
                    )
                }
            }
            attemptId = aid
            val now = timeProvider.now().toEpochMilli()
            questionShownAt = now
            generating = false
            // A materialised mock is stamped MOCK in its attempt row and opened as a CBT run,
            // so it gets the same clock and hidden answers as a timed exam. An offline quiz
            // stays untimed.
            val totalSeconds = if (isExam) timing.secondsPerQuestion * qs.size else 0
            val deadline = if (totalSeconds > 0) now + totalSeconds * 1_000L else 0L
            _state.value = QuizSessionState.Playing(
                questions = qs.map { q ->
                    val opts = runCatching {
                        kotlinx.serialization.json.Json.decodeFromString<List<StoredOption>>(q.options)
                    }.getOrDefault(emptyList())
                    QuizQuestionUi(
                        id = q.id,
                        stem = q.stem,
                        options = opts.map { QuizOption(it.id, it.text) },
                        correctOptionId = q.correctOptionId,
                        explanation = q.explanation,
                    )
                },
                isExam = isExam,
                paperLabel = if (isExam) timing.paper else null,
                totalSeconds = totalSeconds,
                remainingSeconds = totalSeconds,
                deadlineEpochMillis = deadline,
            )
            saveProgress()
            if (isExam) startClock(deadline)
        }
    }

    internal fun restoreProgress(saved: SavedProgress) {
        val questions = saved.questions.map { q ->
            QuizQuestionUi(
                id = q.id,
                stem = q.stem,
                options = q.options.map { QuizOption(it.id, it.text) },
                correctOptionId = q.correctOptionId,
                explanation = q.explanation,
            )
        }
        val answers = saved.answers.map { a ->
            QuizAnswerEntity(
                attemptId = saved.attemptId ?: "",
                questionId = a.questionId,
                selectedOptionId = a.selectedOptionId,
                correct = a.correct,
                answeredAt = a.answeredAt,
                durationMs = a.durationMs,
            )
        }
        attemptId = saved.attemptId
        // Prefer the persisted absolute deadline so a process death or a clock change cannot
        // hand the student more (or less) time than the run actually had left.
        val now = timeProvider.now().toEpochMilli()
        val deadline = if (saved.deadlineEpochMillis > 0) {
            saved.deadlineEpochMillis
        } else if (saved.remainingSeconds > 0) {
            now + saved.remainingSeconds * 1_000L
        } else {
            0L
        }
        val remaining = if (deadline > 0) {
            ((deadline - now) / 1_000).toInt().coerceAtLeast(0)
        } else {
            saved.remainingSeconds.coerceAtLeast(0)
        }
        warnedFive = saved.warnedFive
        warnedOne = saved.warnedOne
        questionShownAt = now
        _state.value = QuizSessionState.Playing(
            questions = questions,
            index = saved.index.coerceIn(0, (questions.size - 1).coerceAtLeast(0)),
            selectedOptionId = saved.selectedOptionId,
            revealed = saved.revealed,
            answers = answers,
            isExam = saved.isExam,
            paperLabel = saved.paperLabel,
            totalSeconds = saved.totalSeconds,
            remainingSeconds = remaining,
            flagged = saved.flagged.toSet(),
            timeWarning = TimeWarning.NONE,
            deadlineEpochMillis = deadline,
        )
        if (saved.isExam) {
            if (remaining > 0 && deadline > 0) {
                startClock(deadline)
            } else {
                // Timer already expired while backgrounded: close the attempt with what was answered.
                viewModelScope.launch { finish() }
            }
        }
    }

    private fun saveProgress() {
        val current = _state.value as? QuizSessionState.Playing ?: return
        val subject = subjectId ?: return
        val progress = SavedProgress(
            subjectId = subject,
            mode = mode.name,
            questions = current.questions.map { q ->
                SavedQuestion(
                    id = q.id,
                    stem = q.stem,
                    options = q.options.map { SavedOption(it.id, it.text) },
                    correctOptionId = q.correctOptionId,
                    explanation = q.explanation,
                )
            },
            index = current.index,
            selectedOptionId = current.selectedOptionId,
            revealed = current.revealed,
            answers = current.answers.map { a ->
                SavedAnswer(
                    questionId = a.questionId,
                    selectedOptionId = a.selectedOptionId,
                    correct = a.correct,
                    answeredAt = a.answeredAt,
                    durationMs = a.durationMs,
                )
            },
            flagged = current.flagged.toList(),
            totalSeconds = current.totalSeconds,
            remainingSeconds = current.remainingSeconds,
            paperLabel = current.paperLabel,
            isExam = current.isExam,
            attemptId = attemptId,
            deadlineEpochMillis = current.deadlineEpochMillis,
            warnedFive = warnedFive,
            warnedOne = warnedOne,
        )
        runCatching { savedStateHandle[PROGRESS_KEY] = Json.encodeToString(progress) }
    }

    /** Records one tap. Ignored once the question is answered, so a double tap cannot flip it. */
    fun answer(optionId: String) {
        val current = _state.value as? QuizSessionState.Playing ?: return
        if (current.revealed) return
        val question = current.current
        val nowMs = timeProvider.now().toEpochMilli()
        val answer = QuizAnswerEntity(
            attemptId = attemptId ?: return,
            questionId = question.id,
            selectedOptionId = optionId,
            correct = optionId == question.correctOptionId,
            answeredAt = nowMs,
            durationMs = (nowMs - questionShownAt).coerceAtLeast(0),
        )
        // In an exam the tap is an answer, not a reveal: the screen shows no correctness until
        // the run is submitted.
        _state.value = current.copy(
            selectedOptionId = optionId,
            revealed = true,
            answers = current.answers + answer,
        )
        saveProgress()
    }

    /** Moves on, or closes the attempt and lets the route open the results screen. */
    fun next() {
        val current = _state.value as? QuizSessionState.Playing ?: return
        if (!current.revealed) return
        if (!current.isLast) {
            questionShownAt = timeProvider.now().toEpochMilli()
            _state.value = current.copy(index = current.index + 1, selectedOptionId = null, revealed = false)
            saveProgress()
            return
        }
        finish()
    }

    /** Toggle the flag-for-review state of a question. */
    fun toggleFlag(questionId: String) {
        val current = _state.value as? QuizSessionState.Playing ?: return
        val flagged = current.flagged.toMutableSet()
        if (questionId in flagged) flagged.remove(questionId) else flagged.add(questionId)
        _state.value = current.copy(flagged = flagged)
        saveProgress()
    }

    /** Jump to a question in the palette. */
    fun goTo(index: Int) {
        val current = _state.value as? QuizSessionState.Playing ?: return
        if (index !in current.questions.indices) return
        val target = current.questions[index]
        val answer = current.answers.firstOrNull { it.questionId == target.id }
        _state.value = current.copy(
            index = index,
            selectedOptionId = answer?.selectedOptionId,
            revealed = answer != null,
        )
        questionShownAt = timeProvider.now().toEpochMilli()
        saveProgress()
    }

    fun acknowledgeTimeWarning() {
        val current = _state.value as? QuizSessionState.Playing ?: return
        _state.value = current.copy(timeWarning = TimeWarning.NONE)
        saveProgress()
    }

    /** Start fresh: discard any saved in-progress run. */
    fun restart() {
        warnedFive = false
        warnedOne = false
        savedStateHandle.remove<String>(PROGRESS_KEY)
        start()
    }

    /** "End exam" or the clock reaching zero: close with whatever has been answered. */
    fun finish() {
        val current = _state.value as? QuizSessionState.Playing ?: return
        timerJob?.cancel()
        timerJob = null
        savedStateHandle.remove<String>(PROGRESS_KEY)
        val attempt = attemptId
        val answers = current.answers
        // Nothing answered in a *quiz* (a back press mid-question) is not a 0% worth recording.
        // An exam that timed out, on the other hand, really did score what it scored.
        if (answers.isEmpty() && !current.isExam) {
            _state.value = QuizSessionState.Finished
            return
        }
        if (attempt == null) {
            _state.value = QuizSessionState.Finished
            return
        }
        val denominator = if (current.isExam) current.questions.size else answers.size
        val score = if (denominator == 0) 0.0 else answers.count { it.correct } * 100.0 / denominator
        viewModelScope.launch {
            runCatching {
                quizDao.completeAttempt(
                    attemptId = attempt,
                    completedAt = timeProvider.now().toEpochMilli(),
                    scorePercent = score,
                    answers = answers,
                )
            }
            // Even if the write failed, leaving the student on a finished run with no way
            // forward would be worse than a results screen with a 0 score; the DAO call is
            // transactional, so a partial attempt cannot exist.
            _state.value = QuizSessionState.Finished
        }
    }

    /**
     * One-shot countdown for exam and CBT runs.
     *
     * The deadline is recomputed from the wall clock each tick rather than decremented, so a
     * device that sleeps mid-exam comes back to the right time left instead of a frozen one.
     */
    private fun startClock(deadlineEpochMillis: Long) {
        timerJob?.cancel()
        if (deadlineEpochMillis <= 0) return
        val endAt = deadlineEpochMillis
        timerJob = viewModelScope.launch {
            while (isActive) {
                val current = _state.value as? QuizSessionState.Playing ?: break
                val remaining = ((endAt - timeProvider.now().toEpochMilli()) / 1_000).toInt()
                if (remaining <= 0) {
                    _state.value = current.copy(remainingSeconds = 0)
                    finish()
                    break
                }
                var warning = current.timeWarning
                // A run shorter than five minutes has no five-minute mark to warn about.
                if (!warnedFive && current.totalSeconds > FIVE_MINUTE_SECONDS &&
                    remaining <= FIVE_MINUTE_SECONDS && remaining > 60
                ) {
                    warning = TimeWarning.FIVE_MIN
                    warnedFive = true
                }
                if (!warnedOne && remaining <= 60) {
                    warning = TimeWarning.ONE_MIN
                    warnedOne = true
                }
                _state.value = current.copy(remainingSeconds = remaining, timeWarning = warning)
                if (warning != current.timeWarning) saveProgress()
                delay(1_000)
            }
        }
    }

    override fun onCleared() {
        timerJob?.cancel()
        timerJob = null
        super.onCleared()
    }

    /** A quiz is short; exam and CBT runs are capped by what one generation can ground. */
    private fun requestedQuestions(): Int =
        if (isExam) minOf(timing.questions, MAX_EXAM_QUESTIONS) else QUIZ_QUESTIONS

    private suspend fun persist(
        quiz: QuizGenerationPipeline.GeneratedQuiz,
        subjectId: String,
        materialId: String,
    ) {
        val now = timeProvider.now().toEpochMilli()
        val subjectName = contentDao.subject(subjectId)?.name ?: "Quiz"
        quizDao.upsertQuiz(
            QuizEntity(
                id = quiz.quizId.value,
                subjectId = subjectId,
                materialId = materialId,
                title = if (isExam) "${timing.paper} — $subjectName" else "$subjectName quiz",
                createdAt = now,
            ),
        )
        quizDao.upsertQuestions(
            quiz.questions.map { question ->
                QuizQuestionEntity(
                    id = question.id.value,
                    quizId = quiz.quizId.value,
                    ordinal = question.ordinal,
                    stem = question.stem.plainText,
                    explanation = question.explanation.plainText,
                    options = Json.encodeToString(
                        question.options.map { StoredOption(it.id, it.text) },
                    ),
                    correctOptionId = question.correctOptionId,
                )
            },
        )
        // The Vault ingest reads the stem from `generated_claims`, owner `QUIZ_STEM`. Writing it
        // here is what makes "Send mistakes to the Vault" produce cards with question text.
        generatedContentDao.upsertClaims(
            quiz.questions.flatMap { question ->
                listOf(
                    GeneratedClaimEntity(
                        id = "${question.id.value}-stem",
                        ownerType = ClaimOwner.QUIZ_STEM,
                        ownerId = question.id.value,
                        ordinal = 0,
                        text = question.stem.plainText,
                        support = SUPPORT_VERIFIED,
                        confidence = 1.0,
                        updatedAt = now,
                    ),
                    GeneratedClaimEntity(
                        id = "${question.id.value}-explanation",
                        ownerType = ClaimOwner.QUIZ_EXPLANATION,
                        ownerId = question.id.value,
                        ordinal = 0,
                        text = question.explanation.plainText,
                        support = SUPPORT_VERIFIED,
                        confidence = 1.0,
                        updatedAt = now,
                    ),
                )
            },
        )
        val attempt = RequestIds.new("attempt").value
        quizDao.insertAttempt(
            QuizAttemptEntity(
                id = attempt,
                quizId = quiz.quizId.value,
                subjectId = subjectId,
                startedAt = now,
                mode = mode.name,
            ),
        )
        attemptId = attempt
    }

    private companion object {
        /** Local identity until sign-in lands; matches the Solver's convention. */
        val LOCAL_USER = UserId("local-user")

        /** Matches the Solver's batched-context size; larger contexts get trimmed downstream. */
        const val MAX_CHUNKS = 12
        const val QUIZ_QUESTIONS = 8

        /**
         * Bounded by what one grounded generation can produce; the real paper's *pace* still
         * applies, so a 12-question JAMB run takes 8 minutes at 40 seconds a question.
         */
        const val MAX_EXAM_QUESTIONS = 12
        const val PROGRESS_KEY = "exam_progress"
        const val FIVE_MINUTE_SECONDS = 300
        const val SUPPORT_VERIFIED = "VERIFIED_QUOTE"

        fun parseMode(raw: String?): StudyMode {
            val parsed = raw?.let { value ->
                StudyMode.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
            } ?: StudyMode.QUIZ
            // READING is the Review tab's pacing, not a question type: never run it here.
            return if (parsed == StudyMode.READING) StudyMode.QUIZ else parsed
        }
    }
}

enum class TimeWarning { NONE, FIVE_MIN, ONE_MIN }

/** One question as the screen needs it; storage stays in the DAO. */
data class QuizQuestionUi(
    val id: String,
    val stem: String,
    val options: List<QuizOption>,
    val correctOptionId: String,
    val explanation: String,
)

sealed interface QuizSessionState {
    /** Writing questions; a whole page takes a while, so the screen says so rather than going blank. */
    data object Generating : QuizSessionState

    /**
     * [emptySubject] separates "there is nothing to quiz yet" (show the Solver CTA) from
     * "the generator could not produce grounded questions" (offer retry).
     */
    data class Failed(val emptySubject: Boolean) : QuizSessionState

    /** Today's free allowance is gone; nothing was generated and nothing was charged. */
    data class QuotaBlocked(
        val resetsAtEpochMillis: Long,
        val limit: Int,
    ) : QuizSessionState

    data class Playing(
        val questions: List<QuizQuestionUi>,
        val index: Int = 0,
        val selectedOptionId: String? = null,
        val revealed: Boolean = false,
        val answers: List<QuizAnswerEntity> = emptyList(),
        /** Exam and CBT runs hide correctness and truth until the end. */
        val isExam: Boolean = false,
        /** The board's paper name, e.g. "JAMB UTME"; null for a plain quiz. */
        val paperLabel: String? = null,
        /** 0 for a quiz (no clock); the real paper's pace × question count otherwise. */
        val totalSeconds: Int = 0,
        val remainingSeconds: Int = 0,
        /** Question ids the student flagged for review. */
        val flagged: Set<String> = emptySet(),
        /** One-shot time warning to acknowledge; NONE when none pending. */
        val timeWarning: TimeWarning = TimeWarning.NONE,
        /** Absolute wall-clock deadline for an exam run; 0 for a quiz or an unset timer. */
        val deadlineEpochMillis: Long = 0L,
    ) : QuizSessionState {
        val current: QuizQuestionUi get() = questions[index]
        val isLast: Boolean get() = index == questions.lastIndex
        val timedOut: Boolean get() = isExam && remainingSeconds <= 0
    }

    /** Attempt closed; the route opens the results screen. */
    data object Finished : QuizSessionState
}

@Serializable
internal data class SavedOption(val id: String, val text: String)

@Serializable
internal data class SavedQuestion(
    val id: String,
    val stem: String,
    val options: List<SavedOption>,
    val correctOptionId: String,
    val explanation: String,
)

@Serializable
internal data class SavedAnswer(
    val questionId: String,
    val selectedOptionId: String?,
    val correct: Boolean,
    val answeredAt: Long,
    val durationMs: Long?,
)

@Serializable
internal data class SavedProgress(
    val subjectId: String,
    val mode: String,
    val questions: List<SavedQuestion>,
    val index: Int,
    val selectedOptionId: String?,
    val revealed: Boolean,
    val answers: List<SavedAnswer>,
    val flagged: List<String>,
    val totalSeconds: Int,
    val remainingSeconds: Int,
    val paperLabel: String?,
    val isExam: Boolean,
    val attemptId: String?,
    val deadlineEpochMillis: Long = 0L,
    val warnedFive: Boolean = false,
    val warnedOne: Boolean = false,
)

/** Stored option shape — mirrors what [com.smartstudy.app.data.repo.MistakeVaultRepository] decodes. */
@Serializable
private data class StoredOption(val id: String, val text: String)

/** Decodes a saved in-progress run, or null when the payload is missing/corrupt. */
internal fun decodeSavedProgress(json: String?): SavedProgress? =
    if (json.isNullOrBlank()) null else runCatching { Json.decodeFromString<SavedProgress>(json) }.getOrNull()
