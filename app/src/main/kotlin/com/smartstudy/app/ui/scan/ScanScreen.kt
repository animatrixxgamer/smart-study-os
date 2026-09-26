package com.smartstudy.app.ui.scan

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.SemanticTheme
import com.smartstudy.app.ui.theme.enterAnimation
import com.smartstudy.core.model.Flashcard
import com.smartstudy.core.model.GroundedClaim
import com.smartstudy.core.model.NoteDoc
import com.smartstudy.core.model.SupportLevel

/**
 * Scan-to-Notes: photo (photo picker, no runtime permission needed) or pasted text →
 * on-device OCR → grounded summary + flashcards.
 *
 * State rendering is exhaustive over [ScanUiState]: the student always sees what stage the
 * work is in and what they can do next. Nothing here is a silent spinner.
 */
@Composable
fun ScanRoute(
    onBack: () -> Unit,
    viewModel: ScanViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // A finished PDF opens the system share sheet (FileProvider-backed, read-only grant).
    androidx.compose.runtime.LaunchedEffect(Unit) {
        viewModel.pdfReady.collect { file -> viewModel.sharePdf(file) }
    }

    ScanScreen(
        state = state,
        onBack = onBack,
        onTextChange = viewModel::updateText,
        onPickImage = { uri -> viewModel.startOcr(uri) },
        onGenerate = viewModel::generate,
        onSolve = viewModel::solve,
        onExportPdf = viewModel::exportPdf,
        onRetry = viewModel::retry,
        onDismissResult = viewModel::dismissResult,
    )
}

@Composable
fun ScanScreen(
    state: ScanUiState,
    onBack: () -> Unit,
    onTextChange: (String) -> Unit,
    onPickImage: (Uri) -> Unit,
    onGenerate: () -> Unit,
    onSolve: () -> Unit,
    onExportPdf: () -> Unit,
    onRetry: () -> Unit,
    onDismissResult: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                )
            }
            Text(
                text = stringResource(R.string.scan_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
        }

        when (state) {
            is ScanUiState.Input -> InputStep(
                text = state.text,
                quotaBanner = state.quotaBanner,
                organizedByAi = state.organizedByAi,
                onTextChange = onTextChange,
                onPickImage = onPickImage,
                onGenerate = onGenerate,
                onSolve = onSolve,
                onExportPdf = onExportPdf,
            )

            ScanUiState.OcrRunning -> StepIndicator(stringResource(R.string.scan_ocr_running))
            ScanUiState.Organizing -> StepIndicator(stringResource(R.string.scan_organizing))
            ScanUiState.Generating -> StepIndicator(stringResource(R.string.scan_generating))

            is ScanUiState.Result -> ResultStep(
                state = state,
                onDone = onDismissResult,
                onExportPdf = onExportPdf,
            )

            is ScanUiState.QuotaBlocked -> QuotaBlockedStep(onBack = onBack)

            is ScanUiState.Failed -> FailedStep(
                state = state,
                onRetry = onRetry,
                onBack = onBack,
            )
        }
    }
}

@Composable
private fun InputStep(
    text: String,
    quotaBanner: String?,
    organizedByAi: Boolean,
    onTextChange: (String) -> Unit,
    onPickImage: (Uri) -> Unit,
    onGenerate: () -> Unit,
    onSolve: () -> Unit,
    onExportPdf: () -> Unit,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onPickImage(uri)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (quotaBanner != null) {
            Text(
                text = stringResource(R.string.scan_quota_banner, quotaBanner),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.enterAnimation(0),
            )
        }

        GradientButton(
            text = stringResource(R.string.scan_pick_photo),
            icon = Icons.Outlined.PhotoLibrary,
            onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            modifier = Modifier.enterAnimation(1),
        )

        Text(
            text = stringResource(R.string.scan_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.enterAnimation(2),
        )

        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp)
                .enterAnimation(3),
            placeholder = { Text(stringResource(R.string.scan_text_hint)) },
            label = { Text(stringResource(R.string.scan_text_label)) },
            shape = RoundedCornerShape(16.dp),
        )

        if (organizedByAi && text.isNotBlank()) {
            Text(
                text = stringResource(R.string.scan_ai_organized_note),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        GradientButton(
            text = stringResource(R.string.scan_generate),
            icon = Icons.Outlined.DocumentScanner,
            onClick = onGenerate,
            enabled = text.trim().length >= MIN_VISIBLE_CHARS,
            modifier = Modifier.enterAnimation(4),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = onSolve,
                enabled = text.trim().length >= MIN_VISIBLE_CHARS,
                modifier = Modifier
                    .weight(1f)
                    .enterAnimation(5),
            ) {
                Icon(
                    Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.scan_solve))
            }
            OutlinedButton(
                onClick = onExportPdf,
                enabled = text.isNotBlank(),
                modifier = Modifier
                    .weight(1f)
                    .enterAnimation(5),
            ) {
                Icon(
                    Icons.Outlined.PictureAsPdf,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.scan_export_pdf))
            }
        }
    }
}

/**
 * Busy state for OCR / generation. The scanner icon pulses so the wait reads as "working", not
 * "stuck"; the label names the stage. Generation can take tens of seconds — an honest busy state
 * is what keeps a student from killing the app mid-request.
 */
@Composable
private fun StepIndicator(label: String) {
    val transition = rememberInfiniteTransition(label = "busyPulse")
    val pulse by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "busyPulseScale",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .graphicsLayer { scaleX = pulse; scaleY = pulse }
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.DocumentScanner,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp),
            )
        }
        Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
    }
}

@Composable
private fun ResultStep(state: ScanUiState.Result, onDone: () -> Unit, onExportPdf: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.enterAnimation(0),
        ) {
            Icon(
                Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = SemanticTheme.colors.success,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = stringResource(R.string.scan_result_title),
                style = MaterialTheme.typography.titleMedium,
            )
        }

        Text(                text = stringResource(R.string.scan_coverage, state.coveragePercent),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.enterAnimation(1),
        )

        state.solutionText?.let { solution ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .enterAnimation(1),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.scan_solution_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(text = solution, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }

        if (state.needsReview) {
            Text(
                text = stringResource(R.string.scan_needs_review),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.enterAnimation(1),
            )
        }

        state.note?.let { note -> NoteCard(note) }

        if (state.cards.isNotEmpty()) {
            Text(
                text = stringResource(R.string.scan_cards_generated, state.cards.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .enterAnimation(2)
                    .semantics { heading() },
            )
            state.cards.forEachIndexed { index, card -> FlashcardPreview(card, index) }
        }

        OutlinedButton(
            onClick = onExportPdf,
            modifier = Modifier
                .fillMaxWidth()
                .enterAnimation(3),
        ) {
            Icon(
                Icons.Outlined.PictureAsPdf,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.scan_export_pdf))
        }

        GradientButton(
            text = stringResource(R.string.scan_done),
            onClick = onDone,
            modifier = Modifier.enterAnimation(3).padding(bottom = 24.dp),
        )
    }
}

@Composable
private fun NoteCard(note: NoteDoc) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .enterAnimation(2),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = note.title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            note.content.claims.forEach { claim -> ClaimRow(claim) }
        }
    }
}

@Composable
private fun ClaimRow(claim: GroundedClaim) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = claim.text, style = MaterialTheme.typography.bodyLarge)
        val labelRes = when (claim.support) {
            SupportLevel.VERIFIED_QUOTE -> R.string.support_verified_quote
            SupportLevel.SUPPORTED_PARAPHRASE -> R.string.support_supported
            SupportLevel.PARTIAL -> R.string.support_partial
            SupportLevel.UNSUPPORTED -> R.string.support_unsupported
        }
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall,
            color = if (claim.isActionable) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun FlashcardPreview(card: Flashcard, index: Int) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .enterAnimation(3 + index % 4),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = card.front.plainText,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = card.back.plainText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuotaBlockedStep(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.error_quota_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.scan_quota_blocked_body),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onBack) { Text(stringResource(R.string.scan_back_to_dashboard)) }
    }
}

@Composable
private fun FailedStep(state: ScanUiState.Failed, onRetry: () -> Unit, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(
                when {
                    state.tooLittleText -> R.string.scan_error_too_little
                    state.ocrFailed -> R.string.scan_error_ocr
                    else -> R.string.error_provider_title
                },
            ),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(
                if (state.ocrFailed) R.string.scan_error_ocr_body else R.string.error_provider_body,
            ),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        if (state.retryable) {
            GradientButton(text = stringResource(R.string.error_retry), onClick = onRetry)
        }
        OutlinedButton(onClick = onBack) { Text(stringResource(R.string.scan_back_to_dashboard)) }
    }
}

/** Below this many characters the OCR result is almost certainly a failed scan, not notes. */
private const val MIN_VISIBLE_CHARS = 80
