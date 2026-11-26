package com.smartstudy.app.ui.voicenotes

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartstudy.core.ai.Chunker
import com.smartstudy.core.ai.ExtractedDocument
import com.smartstudy.core.ai.ExtractedPage
import com.smartstudy.core.ai.FlashcardGenerationPipeline
import com.smartstudy.core.ai.NotesGenerationPipeline
import com.smartstudy.core.common.TimeProvider
import com.smartstudy.core.common.onFailure
import com.smartstudy.core.model.DeckId
import com.smartstudy.core.model.Flashcard
import com.smartstudy.core.model.MaterialId
import com.smartstudy.core.model.NoteDoc
import com.smartstudy.core.model.NoteId
import com.smartstudy.core.model.RequestIds
import com.smartstudy.core.model.SubjectId
import com.smartstudy.core.model.UserId
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Voice Notes → Flashcards state machine.
 *
 * The transcript is treated as **just another capture source**: once dictated text exists it
 * flows into the exact same grounded pipelines every capture path uses (chunk → notes + flashcards
 * → grounding validation), so citations, honesty labels and quota behaviour are identical to
 * scanning. No new AI surface, no second prompt path.
 */
@HiltViewModel
class VoiceNotesViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val notesPipeline: NotesGenerationPipeline,
    private val flashcardsPipeline: FlashcardGenerationPipeline,
    private val timeProvider: TimeProvider,
) : ViewModel() {

    private val _state = MutableStateFlow<VoiceNotesUiState>(VoiceNotesUiState.Idle)
    val state: StateFlow<VoiceNotesUiState> = _state.asStateFlow()

    private val userId = UserId("local-user")
    private val subjectId = SubjectId("default-subject")

    /** Cumulative finalized transcript across record sessions. */
    private var transcript: StringBuilder = StringBuilder()

    private var transcriptionJob: Job? = null
    private var transcriber: OnDeviceTranscriber? = null

    fun onMicPermission(granted: Boolean) {
        if (!granted) {
            _state.value = VoiceNotesUiState.MicDenied
            return
        }
        if (_state.value is VoiceNotesUiState.Idle) {
            _state.value =
                if (OnDeviceTranscriber.isSupported(appContext)) {
                    VoiceNotesUiState.Ready(transcriptText = transcript.toString())
                } else {
                    VoiceNotesUiState.Unsupported
                }
        }
    }

    /** Starts (or resumes) a dictation session; finalized sentences append to the transcript. */
    fun startRecording() {
        if (_state.value is VoiceNotesUiState.Recording) return
        val recognizer = transcriber ?: OnDeviceTranscriber(appContext).also { transcriber = it }
        val events = recognizer.events(Locale.getDefault().toLanguageTag())
        _state.value = VoiceNotesUiState.Recording(partial = "", transcriptText = transcript.toString())
        transcriptionJob = viewModelScope.launch {
            events.collect { event ->
                val current = _state.value
                when (event) {
                    is TranscriptionEvent.Partial -> {
                        if (current is VoiceNotesUiState.Recording) {
                            _state.value = current.copy(partial = event.text)
                        }
                    }

                    is TranscriptionEvent.Final -> {
                        transcript.append(event.text.trim()).append(' ')
                        if (current is VoiceNotesUiState.Recording) {
                            _state.value = current.copy(partial = "", transcriptText = transcript.toString())
                        }
                    }

                    is TranscriptionEvent.Failed -> {
                        // Silence / service hiccups end the session but KEEP the transcript.
                        if (current is VoiceNotesUiState.Recording) {
                            _state.value = VoiceNotesUiState.Ready(
                                transcriptText = transcript.toString(),
                                noticeRes = when (event.reason) {
                                    FailureReason.NO_MATCH -> com.smartstudy.app.R.string.voice_notes_no_match
                                    FailureReason.AUDIO_ERROR -> com.smartstudy.app.R.string.voice_notes_mic_error
                                    else -> com.smartstudy.app.R.string.voice_notes_service_error
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    fun stopRecording() {
        transcriptionJob?.cancel()
        transcriptionJob = null
        if (_state.value is VoiceNotesUiState.Recording) {
            _state.value = VoiceNotesUiState.Ready(transcriptText = transcript.toString())
        }
    }

    /** Student edits the dictated text before generating — the transcript is theirs to fix. */
    fun updateTranscript(text: String) {
        transcript = StringBuilder(text)
        val current = _state.value
        if (current is VoiceNotesUiState.Ready) {
            _state.value = current.copy(transcriptText = text)
        }
    }

    /** Feeds the transcript into the SAME grounded generation pipelines as every other input. */
    fun generate() {
        val text = transcript.toString().trim()
        if (text.length < MIN_TEXT_CHARS) {
            _state.value = VoiceNotesUiState.Failed(tooLittleText = true)
            return
        }
        _state.value = VoiceNotesUiState.Generating
        viewModelScope.launch {
            val now = timeProvider.now()
            val materialId = MaterialId(RequestIds.new("voice").value)
            val document = ExtractedDocument(
                materialId = materialId,
                userId = userId,
                pages = listOf(ExtractedPage(pageNumber = 1, text = text)),
            )
            val chunks = Chunker.chunk(document, Chunker.Config.COMPACT)
            val candidates = chunks.map { it to 1.0 }
            val languageTag = Locale.getDefault().toLanguageTag()

            val noteOutcome = notesPipeline.generate(
                NotesGenerationPipeline.Request(
                    userId = userId,
                    subjectId = subjectId,
                    materialId = materialId,
                    noteId = NoteId(RequestIds.new("note").value),
                    sourceTitle = defaultTitle(text),
                    languageTag = languageTag,
                    candidates = candidates,
                ),
            )
            val note = (noteOutcome as? com.smartstudy.core.common.Outcome.Success)?.value?.first

            val cardsOutcome = flashcardsPipeline.generate(
                FlashcardGenerationPipeline.Request(
                    userId = userId,
                    subjectId = subjectId,
                    materialId = materialId,
                    deckId = DeckId(RequestIds.new("deck").value),
                    deckName = defaultTitle(text),
                    languageTag = languageTag,
                    requestedCardCount = REQUESTED_CARDS,
                    candidates = candidates,
                ),
            )
            val cards = (cardsOutcome as? com.smartstudy.core.common.Outcome.Success)?.value?.cards.orEmpty()

            _state.value = if (note == null && cards.isEmpty()) {
                VoiceNotesUiState.Failed()
            } else {
                VoiceNotesUiState.Result(
                    note = note,
                    cards = cards,
                    coveragePercent = ((note?.content?.coverage ?: 0.0) * 100).toInt(),
                )
            }
        }
    }

    /** Back to the editor with the transcript kept, so the student can retry cheaply. */
    fun dismissResult() {
        _state.value = VoiceNotesUiState.Ready(transcriptText = transcript.toString())
    }

    fun discard() {
        transcript = StringBuilder()
        _state.value = VoiceNotesUiState.Ready(transcriptText = "")
    }

    public override fun onCleared() {
        transcriptionJob?.cancel()
        super.onCleared()
    }

    private fun defaultTitle(text: String): String =
        text.lineSequence().firstOrNull { it.length > 3 }?.take(40) ?: "Recorded lecture"

    private companion object {
        const val MIN_TEXT_CHARS = 80
        const val REQUESTED_CARDS = 8
    }
}

/** One screen, every state deliberate — mirrors the Solver screen's state shape on purpose. */
sealed interface VoiceNotesUiState {
    /** Waiting for mic permission. */
    data object Idle : VoiceNotesUiState

    /** Permission denied: the screen explains and offers to re-request. */
    data object MicDenied : VoiceNotesUiState

    /** No speech recognition on this device. */
    data object Unsupported : VoiceNotesUiState

    data class Recording(
        val partial: String,
        val transcriptText: String,
    ) : VoiceNotesUiState

    data class Ready(
        val transcriptText: String,
        val noticeRes: Int? = null,
    ) : VoiceNotesUiState

    data object Generating : VoiceNotesUiState

    data class Result(
        val note: NoteDoc?,
        val cards: List<Flashcard>,
        val coveragePercent: Int,
    ) : VoiceNotesUiState

    data class Failed(val tooLittleText: Boolean = false) : VoiceNotesUiState
}
