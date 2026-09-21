package com.smartstudy.app.ui.scan

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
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

    ScanScreen(
        state = state,
        onBack = onBack,
        onTextChange = viewModel::updateText,
        onPickImage = { uri -> viewModel.startOcr(uri) },
        onGenerate = viewModel::generate,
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
                onTextChange = onTextChange,
                onPickImage = onPickImage,
                onGenerate = onGenerate,
            )

            ScanUiState.OcrRunning -> StepIndicator(stringResource(R.string.scan_ocr_running))

            ScanUiState.Generating -> StepIndicator(stringResource(R.string.scan_generating))

            is ScanUiState.Result -> ResultStep(
                state = state,
                onDone = onDismissResult,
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
    onTextChange: (String) -> Unit,
    onPickImage: (Uri) -> Unit,
    onGenerate: () -> Unit,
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
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Outlined.PhotoLibrary, contentDescription = null)
                Text(
                    text = stringResource(R.string.scan_pick_photo),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        Text(
            text = stringResource(R.string.scan_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp),
            placeholder = { Text(stringResource(R.string.scan_text_hint)) },
            label = { Text(stringResource(R.string.scan_text_label)) },
        )

        Button(
            onClick = onGenerate,
            enabled = text.trim().length >= MIN_VISIBLE_CHARS,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.scan_generate))
        }
    }
}

@Composable
private fun StepIndicator(label: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator()
        Text(label, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ResultStep(state: ScanUiState.Result, onDone: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.needsReview) {
            Text(
                text = stringResource(R.string.scan_needs_review),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        Text(
            text = stringResource(R.string.scan_coverage, state.coveragePercent),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        state.note?.let { note -> NoteCard(note) }

        if (state.cards.isNotEmpty()) {
            Text(
                text = stringResource(R.string.scan_cards_generated, state.cards.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            state.cards.forEach { card -> FlashcardPreview(card) }
        }

        Button(onClick = onDone, modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(stringResource(R.string.scan_done))
        }
    }
}

@Composable
private fun NoteCard(note: NoteDoc) {
    Card(modifier = Modifier.fillMaxWidth()) {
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
private fun FlashcardPreview(card: Flashcard) {
    Card(modifier = Modifier.fillMaxWidth()) {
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
        modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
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
        )
        OutlinedButton(onClick = onBack) { Text(stringResource(R.string.scan_back_to_dashboard)) }
    }
}

@Composable
private fun FailedStep(state: ScanUiState.Failed, onRetry: () -> Unit, onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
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
        )
        if (state.retryable) {
            Button(onClick = onRetry) { Text(stringResource(R.string.error_retry)) }
        }
        OutlinedButton(onClick = onBack) { Text(stringResource(R.string.scan_back_to_dashboard)) }
    }
}

/** Below this many characters the OCR result is almost certainly a failed scan, not notes. */
private const val MIN_VISIBLE_CHARS = 80
