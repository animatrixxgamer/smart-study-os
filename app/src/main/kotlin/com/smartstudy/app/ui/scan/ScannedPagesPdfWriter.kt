package com.smartstudy.app.ui.scan

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.text.LineBreaker
import android.net.Uri
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.smartstudy.core.common.AppError
import com.smartstudy.core.common.Outcome
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns the AI-organized text of scanned pages into a paginated PDF the student can share
 * or print. Framework-only (`android.graphics.pdf.PdfDocument`): no new dependency, works
 * offline, and the file lands in `cache/share/` — the directory the manifest's FileProvider
 * already exposes read-only to the share sheet.
 */
@Singleton
class ScannedPagesPdfWriter @Inject constructor(
    @ApplicationContext private val appContext: Context,
) {
    /**
     * Writes [title] + [body] as a paginated A4 PDF.
     *
     * Pagination is measurement-driven: text is laid out per page at a fixed width, and
     * whenever the layout exceeds the page height the overflow continues on a fresh page —
     * so any amount of text renders correctly.
     */
    fun write(title: String, body: String): Outcome<File> = try {
        val document = PdfDocument()
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textSize = 12f * appContext.resources.displayMetrics.density
        }
        val titlePaint = TextPaint(paint).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 18f * appContext.resources.displayMetrics.density
        }

        val margins = PAGE_MARGIN_DP * appContext.resources.displayMetrics.density
        val contentWidth = (PAGE_WIDTH_DP * appContext.resources.displayMetrics.density - margins * 2).toInt()
        val contentHeight = (PAGE_HEIGHT_DP * appContext.resources.displayMetrics.density - margins * 2).toInt()
        val startY = margins + titlePaint.textSize * 2f

        var pageNumber = 1
        var page = document.startPage(page(pageNumber))
        var cursor = startY
        val titleLayout = staticLayout(title, titlePaint, contentWidth)
        titleLayout.draw(page.canvas.apply { translate(margins, margins) })
        cursor += titleLayout.height + paint.textSize

        body.lineSequence().forEach { paragraph ->
            if (cursor + paint.textSize > margins + contentHeight) {
                document.finishPage(page)
                pageNumber += 1
                page = document.startPage(page(pageNumber))
                cursor = margins
            }
            val layout = staticLayout(paragraph, paint, contentWidth)
            layout.draw(page.canvas.apply { translate(margins, cursor) })
            cursor += layout.height + paint.textSize * 0.6f
        }
        document.finishPage(page)

        val dir = File(appContext.cacheDir, "share").apply { mkdirs() }
        val file = File(dir, "${title.take(24).replace(Regex("[^A-Za-z0-9-_ ]"), "").trim().ifEmpty { "scan" }}.pdf")
        file.outputStream().use(document::writeTo)
        document.close()
        Outcome.Success(file)
    } catch (failure: Throwable) {
        Outcome.Failure(AppError.Storage("PDF export failed: ${failure.message}", failure))
    }

    /** Opens the system share sheet on a [File] inside `cache/share/` (FileProvider-backed). */
    fun share(file: File, chooserTitle: String) {
        val uri: Uri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        appContext.startActivity(
            Intent.createChooser(intent, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun page(number: Int) = PdfDocument.PageInfo.Builder(
        (PAGE_WIDTH_DP * appContext.resources.displayMetrics.density).toInt(),
        (PAGE_HEIGHT_DP * appContext.resources.displayMetrics.density).toInt(),
        number,
    ).create()

    private fun staticLayout(text: String, paint: TextPaint, width: Int): StaticLayout {
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
        return builder.build()
    }

    private companion object {
        const val PAGE_WIDTH_DP = 595 // A4 at 72 dpi
        const val PAGE_HEIGHT_DP = 842
        const val PAGE_MARGIN_DP = 40f
    }
}
