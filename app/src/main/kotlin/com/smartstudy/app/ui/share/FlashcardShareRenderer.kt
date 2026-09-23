package com.smartstudy.app.ui.share

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Renders a flashcard as a branded 1080-wide bitmap for sharing.
 *
 * Everything is drawn with system paints — no view hierarchy, no Compose capture — so it works
 * from any screen and costs nothing at app start. The card carries the brand gradient, the
 * subject, both faces, and the app name: every share is organic marketing (see the launch
 * plan), so the footer is part of the design, not an afterthought.
 */
@Singleton
class FlashcardShareRenderer @Inject constructor() {

    suspend fun render(context: Context, subject: String, front: String, back: String): Bitmap =
        withContext(Dispatchers.Default) {
            val width = 1080
            val margin = 64f
            val corner = 48f

            val subjectPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = SUBJECT_COLOR
                textSize = 34f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                letterSpacing = 0.12f
            }
            val frontPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = WHITE
                textSize = 56f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val backPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = WHITE_90
                textSize = 46f
            }
            val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = WHITE_70
                textSize = 32f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }

            val contentWidth = (width - 2 * margin).toInt()
            val subjectLayout = staticLayout(subject.uppercase(), subjectPaint, contentWidth)
            val frontLayout = staticLayout(front, frontPaint, contentWidth)
            val backLayout = staticLayout(back, backPaint, contentWidth)

            val footer = "Retain · AI Study Companion"
            val dividerGap = 36f
            val height = (
                margin + subjectLayout.height + 24 +
                    frontLayout.height + dividerGap +
                    2 + dividerGap + // divider
                    backLayout.height + margin +
                    56 + margin * 0.6f
                ).toInt()

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            // Brand gradient background with rounded corners on a transparent stage.
            val stage = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val stageCanvas = Canvas(stage)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    intArrayOf(BRAND_TOP, BRAND_BOTTOM),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            stageCanvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), corner, corner, bg)
            canvas.drawBitmap(stage, 0f, 0f, null)

            var y = margin
            canvas.drawLayout(subjectLayout, margin, y)
            y += subjectLayout.height + 24
            canvas.drawLayout(frontLayout, margin, y)
            y += frontLayout.height + dividerGap

            // Divider: a short amber accent bar, echoing the logo's dot.
            val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AMBER }
            canvas.drawRoundRect(RectF(margin, y, margin + 140f, y + 6f), 3f, 3f, accent)
            y += 6f + dividerGap

            canvas.drawLayout(backLayout, margin, y)
            y += backLayout.height + margin * 0.6f

            // Footer with the orange dot from the logo.
            canvas.drawCircle(margin + 10f, y + 12f, 10f, accent)
            canvas.drawText(footer, margin + 34f, y + 24f, footerPaint)

            bitmap
        }

    /** Writes the bitmap into the FileProvider-scoped cache dir and returns a share intent. */
    suspend fun shareIntent(context: Context, subject: String, front: String, back: String): Intent? {
        val bitmap = render(context, subject, front, back)
        return withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val file = File(dir, "retain-card.png")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 95, it) }
            bitmap.recycle()
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    private fun Canvas.drawLayout(layout: StaticLayout, x: Float, y: Float) {
        withTranslation(x, y) { layout.draw(this) }
    }

    private inline fun Canvas.withTranslation(x: Float, y: Float, block: Canvas.() -> Unit) {
        val checkpoint = save()
        translate(x, y)
        try {
            block()
        } finally {
            restoreToCount(checkpoint)
        }
    }

    private fun staticLayout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.25f)
            .build()

    private companion object {
        val WHITE = 0xFFFFFFFF.toInt()
        val WHITE_90 = 0xE6FFFFFF.toInt()
        val WHITE_70 = 0xB3FFFFFF.toInt()
        val SUBJECT_COLOR = 0xCCD9E4FF.toInt()
        val AMBER = 0xFFFBA913.toInt()
        val BRAND_TOP = 0xFF5A4BFF.toInt()
        val BRAND_BOTTOM = 0xFF2E5AAC.toInt()
    }
}
