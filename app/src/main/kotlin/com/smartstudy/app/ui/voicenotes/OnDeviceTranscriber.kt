package com.smartstudy.app.ui.voicenotes

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.MainThread
import java.util.Locale
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Live transcription events; the UI renders a running transcript + a final result counter.
 */
sealed interface TranscriptionEvent {
    /** Partial hypothesis while the student is talking. */
    data class Partial(val text: String) : TranscriptionEvent

    /** A finalized sentence. Arrives repeatedly during one session. */
    data class Final(val text: String) : TranscriptionEvent

    data class Failed(val reason: FailureReason) : TranscriptionEvent
}

enum class FailureReason {
    /** No SpeechRecognizer on this device (rare AOSP builds). */
    UNAVAILABLE,

    /** Mic permission denied or audio error. */
    AUDIO_ERROR,

    /** Recognition service busy or failed. */
    SERVICE_ERROR,

    /** Student said nothing the service could hear. */
    NO_MATCH,
}

/**
 * On-device dictation via the platform [SpeechRecognizer].
 *
 * Why this and not a cloud ASR: the transcript is study material — the same privacy rule that
 * keeps OCR on-device (`scan_privacy_note`) applies to spoken notes. `androidx SpeechRecognizer`
 * on Play services builds runs entirely on-device; no text leaves the phone. Zero new
 * dependencies — this is the same `android.speech` API the platform ships.
 *
 * Long-lecture caveat (honest, stated in the UI): platform recognition sessions end after a
 * few minutes of silence. [VoiceNotesViewModel] simply keeps appending finalized sentences,
 * so the student taps Record again and continues — transcript is cumulative either way.
 */
class OnDeviceTranscriber(
    private val context: Context,
) {
    fun events(languageTag: String): Flow<TranscriptionEvent> = callbackFlow {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            trySend(TranscriptionEvent.Failed(FailureReason.UNAVAILABLE))
            close()
            return@callbackFlow
        }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        val listener = object : RecognitionListener {
            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!text.isNullOrBlank()) trySend(TranscriptionEvent.Partial(text))
            }

            override fun onResults(results: Bundle?) {
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!text.isNullOrBlank()) {
                    trySend(TranscriptionEvent.Final(text))
                } else {
                    trySend(TranscriptionEvent.Failed(FailureReason.NO_MATCH))
                }
            }

            override fun onError(error: Int) {
                trySend(
                    TranscriptionEvent.Failed(
                        when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> FailureReason.NO_MATCH
                            SpeechRecognizer.ERROR_AUDIO -> FailureReason.AUDIO_ERROR
                            else -> FailureReason.SERVICE_ERROR
                        },
                    ),
                )
            }

            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
        recognizer.setRecognitionListener(listener)

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        recognizer.startListening(intent)

        awaitClose {
            // SpeechRecognizer must be destroyed on its creation thread; destroy() is safe
            // from any thread per the platform docs, stop first so the mic indicator clears.
            runCatching {
                recognizer.stopListening()
                recognizer.destroy()
            }
        }
    }

    companion object {
        /** UI helper: can this device dictate at all? Checked before showing the record UI. */
        @MainThread
        fun isSupported(context: Context): Boolean =
            SpeechRecognizer.isRecognitionAvailable(context)
    }
}
