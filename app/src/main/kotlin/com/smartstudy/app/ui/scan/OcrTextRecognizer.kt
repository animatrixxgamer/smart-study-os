package com.smartstudy.app.ui.scan

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * On-device OCR via ML Kit.
 *
 * Privacy property this depends on (see the manifest): recognition runs **on the device**, so
 * scanned text never leaves it before the student explicitly chooses to generate from it.
 * The Latin recognizer is used for the MVP; **Verify** the current ML Kit docs before adding
 * Chinese/Japanese/Korean/Devanagari recognizer variants (separate models, larger downloads).
 */
class OcrTextRecognizer {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /** Runs OCR on the image behind [uri]; throws on failure so the caller maps to [AppError.Ocr]. */
    suspend fun recognize(context: Context, uri: Uri): String {
        val image = InputImage.fromFilePath(context, uri) // throws IOException on unreadable Uri
        val mlText = suspendCancellableCoroutine { continuation ->
            recognizer.process(image)
                .addOnSuccessListener { text -> if (continuation.isActive) continuation.resume(text) }
                .addOnFailureListener { failure -> if (continuation.isActive) continuation.resumeWithException(failure) }
        }
        return format(mlText)
    }

    fun close() = recognizer.close()

    /**
     * Line-per-line join: preserves the visual structure of notes (headings, list items,
     * formula lines) that the paragraph-based block splitter in `Chunker` keys on, without
     * the recognition-block artifacts (columns, footnote boxes) merging unrelated lines.
     */
    private fun format(mlText: com.google.mlkit.vision.text.Text): String =
        mlText.textBlocks
            .joinToString(separator = "\n\n") { block -> block.lines.joinToString("\n") { it.text } }
            .trim()
}
