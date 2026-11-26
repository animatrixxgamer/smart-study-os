package com.smartstudy.app.ui.solver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.smartstudy.core.ai.ProblemImage
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Turns a picked photo into the payload the solver sends.
 *
 * The image is **not** OCR'd: the page itself goes to the model, which is what keeps diagrams,
 * charts, options and handwriting readable. To keep that affordable the photo is downscaled to
 * [MAX_DIMENSION] on its long edge and re-encoded as JPEG — a modern phone photo is 4–12 MB and
 * several thousand pixels wide, far more than a page of working needs, and the upload is the part
 * of the request the student actually feels.
 */
object ProblemPhoto {

    /** Long-edge cap. ~1600 px still resolves small subscripts and diagram labels. */
    private const val MAX_DIMENSION = 1600
    private const val JPEG_QUALITY = 85
    const val MIME_TYPE = "image/jpeg"

    /**
     * Reads, downscales and base64-encodes [uri]. Throws when the image cannot be decoded; the
     * ViewModel maps that to the "that photo couldn't be read" state.
     */
    suspend fun read(context: Context, uri: Uri): ProblemImage = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver

        // First pass: dimensions only, so a 50 MP photo is never fully decoded into memory.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            error("Unreadable image: ${bounds.outWidth}x${bounds.outHeight}")
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight)
        }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: error("Unreadable image stream")

        val scaled = scaleToLimit(decoded)
        val bytes = ByteArrayOutputStream().use { buffer ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, buffer)
            buffer.toByteArray()
        }
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()

        ProblemImage(mimeType = MIME_TYPE, base64 = Base64.encodeToString(bytes, Base64.NO_WRAP))
    }

    /** Power-of-two decimation that lands the decode near (not far below) [MAX_DIMENSION]. */
    private fun sampleSizeFor(width: Int, height: Int): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= MAX_DIMENSION) sample *= 2
        return sample
    }

    private fun scaleToLimit(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_DIMENSION) return bitmap
        val ratio = MAX_DIMENSION.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }
}
