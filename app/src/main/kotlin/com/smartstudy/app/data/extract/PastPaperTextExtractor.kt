package com.smartstudy.app.data.extract

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import java.io.File

/**
 * Turns a photo or PDF the student already owns into plain text that can be saved as a
 * `PAST_PAPER` material. Everything runs on-device: ML Kit OCR and [PdfRenderer] never send
 * bytes off the phone, matching the manifest's privacy promise.
 *
 * The result is best-effort text; the student reviews and edits it before it is stored.
 */
object PastPaperTextExtractor {

    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Extracts text from an image (photo from camera or gallery). */
    suspend fun fromImage(context: Context, uri: Uri): String {
        return try {
            val image = InputImage.fromFilePath(context, uri)
            recognizer.process(image).await().text.trim()
        } catch (e: Exception) {
            ""
        }
    }

    /** Renders each PDF page to a bitmap and OCRs it. */
    suspend fun fromPdf(context: Context, uri: Uri): String {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return ""
        val renderer = PdfRenderer(pfd)
        val sb = StringBuilder()
        try {
            for (i in 0 until renderer.pageCount) {
                val page = renderer.openPage(i)
                var bitmap: Bitmap? = null
                try {
                    val scale = 2 // 2x for OCR quality
                    val width = page.width * scale
                    val height = page.height * scale
                    bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val text = recognizer.process(InputImage.fromBitmap(bitmap, 0)).await().text
                    if (text.isNotBlank()) {
                        if (sb.isNotEmpty()) sb.append("\n\n")
                        sb.append("--- Page ${i + 1} ---\n")
                        sb.append(text.trim())
                    }
                } catch (e: Exception) {
                    // Drop the failed page and keep going; a single bad page must not kill the import.
                } finally {
                    bitmap?.recycle()
                    runCatching { page.close() }
                }
            }
        } catch (e: Exception) {
            // fall through; return whatever was collected
        } finally {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
        return sb.toString().trim()
    }

    /** Best-effort: pick the right extractor from the mime type / file name. */
    suspend fun extract(context: Context, uri: Uri, mime: String?): String {
        val m = mime?.lowercase().orEmpty()
        return if (m.contains("pdf") || uri.toString().lowercase().endsWith(".pdf")) {
            fromPdf(context, uri)
        } else {
            fromImage(context, uri)
        }
    }
}