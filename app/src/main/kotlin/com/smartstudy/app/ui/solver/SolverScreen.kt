package com.smartstudy.app.ui.solver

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
import com.smartstudy.app.ui.ads.RewardedScanRoute
import com.smartstudy.app.ui.theme.BrandColors
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.SemanticTheme
import com.smartstudy.app.ui.theme.enterAnimation
import com.smartstudy.core.ai.SolvedProblem
import com.smartstudy.core.model.Flashcard

/**
 * Solver: photograph a problem (or type it) and get a worked, step-by-step solution.
 *
 * This replaced the old Scan screen on purpose. That flow extracted text from a photo and handed
 * the characters to the model, which quietly excluded most of what students actually get stuck on —
 * word problems, multiple-choice items, a page with six questions, diagrams and charts, chemistry.
 * The photo now travels intact, so those cases are in scope rather than listed as limitations.
 */
@Composable
fun SolverRoute(
    onUpgrade: () -> Unit = {},
    viewModel: SolverViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The rewarded-scan offer lives here too: a student blocked mid-question should not have to
    // navigate away to the dashboard to earn a solve and come back with their question lost.
    var rewardedSheetVisible by remember { mutableStateOf(false) }

    // Returning from the paywall must re-check the purchase: the blocked screen releases itself
    // as soon as the entitlement flow reports unlimited scans. Quota comes along so bonus scans
    // earned elsewhere are visible without a detour.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshEntitlement()
        viewModel.refreshQuota()
    }

    SolverScreen(
        state = state,
        onTextChange = viewModel::updateText,
        onPickPhoto = viewModel::solvePhoto,
        onSolve = viewModel::solveText,
        onChooseSubject = viewModel::chooseSubject,
        onRetry = viewModel::retry,
        onSolveAnother = viewModel::solveAnother,
        onDismissError = viewModel::dismissError,
        onMakeFlashcards = viewModel::makeFlashcards,
        onUpgrade = onUpgrade,
        onEarnScans = { rewardedSheetVisible = true },
    )

    // Closing the sheet re-reads the quota; a credit that landed while the ad played unblocks the
    // screen immediately (see SolverViewModel.releaseQuotaBlock).
    if (rewardedSheetVisible) {
        RewardedScanRoute(
            onUpgrade = {
                rewardedSheetVisible = false
                onUpgrade()
            },
            onDismiss = {
                rewardedSheetVisible = false
                viewModel.refreshQuota()
            },
        )
    }
}

@Composable
fun SolverScreen(
    state: SolverUiState,
    onTextChange: (String) -> Unit,
    onPickPhoto: (Uri) -> Unit,
    onSolve: () -> Unit,
    onRetry: () -> Unit,
    onSolveAnother: () -> Unit,
    onDismissError: () -> Unit,
    onMakeFlashcards: () -> Unit,
    onChooseSubject: (com.smartstudy.app.data.subject.StudySubject) -> Unit = {},
    onUpgrade: () -> Unit = {},
    /** Opens the rewarded-ad offer from the out-of-scans screen. */
    onEarnScans: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.solver_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier
                .padding(top = 16.dp)
                .semantics { heading() },
        )

        when (state) {
            is SolverUiState.Input -> InputStep(
                state = state,
                onTextChange = onTextChange,
                onPickPhoto = onPickPhoto,
                onSolve = onSolve,
                onChooseSubject = onChooseSubject,
            )

            is SolverUiState.Solving -> SolvingStep(fromPhoto = state.fromPhoto)

            is SolverUiState.Result -> ResultStep(
                state = state,
                onSolveAnother = onSolveAnother,
                onMakeFlashcards = onMakeFlashcards,
            )

            is SolverUiState.QuotaBlocked -> QuotaBlockedStep(
                state = state,
                onDismiss = onDismissError,
                onUpgrade = onUpgrade,
                onEarnScans = onEarnScans,
            )

            is SolverUiState.Failed -> FailedStep(
                state = state,
                onRetry = onRetry,
                onDismiss = onDismissError,
            )
        }
    }
}

@Composable
private fun InputStep(
    state: SolverUiState.Input,
    onTextChange: (String) -> Unit,
    onPickPhoto: (Uri) -> Unit,
    onSolve: () -> Unit,
    onChooseSubject: (com.smartstudy.app.data.subject.StudySubject) -> Unit,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onPickPhoto(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.quotaBanner?.let { banner ->
            Text(
                text = stringResource(R.string.solver_quota_banner, banner),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.enterAnimation(0),
            )
        }

        // The differentiator, stated plainly: this is the list the old OCR flow had to call
        // "not supported". Keeping it visible manages expectations before the photo is taken.
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .enterAnimation(0),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = RoundedCornerShape(20.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.solver_capabilities_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = stringResource(R.string.solver_capabilities_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Subject picker. "General" is a real default, not an empty state: most pasted
        // questions need no filing at all, but a Chemistry equation should not have to pretend
        // to be General either.
        Text(
            text = stringResource(R.string.solver_subject_label),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(com.smartstudy.app.data.subject.Subjects.ALL, key = { it.id }) { subject ->
                FilterChip(
                    selected = subject.id == state.subject.id,
                    onClick = { onChooseSubject(subject) },
                    label = { Text(subject.name) },
                )
            }
        }

        GradientButton(
            text = stringResource(R.string.solver_pick_photo),
            icon = Icons.Outlined.PhotoLibrary,
            onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            modifier = Modifier.enterAnimation(1),
        )

        Text(
            text = stringResource(R.string.solver_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.enterAnimation(2),
        )

        OutlinedTextField(
            value = state.text,
            onValueChange = onTextChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 140.dp)
                .enterAnimation(3),
            placeholder = { Text(stringResource(R.string.solver_text_hint)) },
            label = { Text(stringResource(R.string.solver_text_label)) },
            shape = RoundedCornerShape(16.dp),
        )

        GradientButton(
            text = stringResource(R.string.solver_solve),
            icon = Icons.Outlined.AutoAwesome,
            onClick = onSolve,
            enabled = state.text.trim().length >= MIN_QUESTION_CHARS,
            modifier = Modifier.enterAnimation(4),
        )

        // Room for the bottom bar's shadow so the last control is never half-hidden.
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * Busy state: pulsing icon, a label that names the stage, and a progress ring. Solving a whole page
 * can take a while, so silence here reads as a hang.
 */
@Composable
private fun SolvingStep(fromPhoto: Boolean) {
    val transition = rememberInfiniteTransition(label = "solverBusy")
    val pulse by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "solverPulseScale",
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
                Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp),
            )
        }
        Text(
            text = stringResource(
                if (fromPhoto) R.string.solver_reading else R.string.solver_solving,
            ),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
    }
}

@Composable
private fun ResultStep(
    state: SolverUiState.Result,
    onSolveAnother: () -> Unit,
    onMakeFlashcards: () -> Unit,
) {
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
                text = stringResource(R.string.solver_result_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (state.problems.size > 1) {
                Text(
                    text = stringResource(R.string.solver_problem_count, state.problems.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        state.problems.forEachIndexed { index, problem ->
            ProblemCard(problem = problem, index = index)
        }

        if (state.cards.isNotEmpty()) {
            Text(
                text = pluralStringResource(R.plurals.solver_cards_title, state.cards.size, state.cards.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .enterAnimation(2)
                    .semantics { heading() },
            )
            state.cards.forEachIndexed { index, card -> FlashcardPreview(card, index) }
        }

        if (state.cardsSaved > 0) {
            Text(
                text = pluralStringResource(R.plurals.solver_cards_added, state.cardsSaved, state.cardsSaved),
                style = MaterialTheme.typography.bodyMedium,
                color = SemanticTheme.colors.success,
                modifier = Modifier.enterAnimation(2),
            )
        }

        if (state.cardsSaveFailed) {
            Text(
                text = stringResource(R.string.solver_cards_save_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.enterAnimation(2),
            )
        }

        if (state.cardsFailed) {
            Text(
                text = stringResource(R.string.solver_cards_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.enterAnimation(2),
            )
        }

        OutlinedButton(
            onClick = onMakeFlashcards,
            enabled = !state.cardsGenerating && state.cards.isEmpty(),
            modifier = Modifier
                .fillMaxWidth()
                .enterAnimation(3),
        ) {
            Icon(
                Icons.Outlined.Style,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(
                    if (state.cardsGenerating) R.string.solver_cards_generating else R.string.solver_make_cards,
                ),
            )
        }

        GradientButton(
            text = stringResource(R.string.solver_solve_another),
            onClick = onSolveAnother,
            modifier = Modifier
                .enterAnimation(3)
                .padding(bottom = 24.dp),
        )
    }
}

/**
 * One solved problem: the restatement, the answer (visually first — that is what the student
 * checks), then the numbered working.
 */
@Composable
private fun ProblemCard(problem: SolvedProblem, index: Int) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .enterAnimation(1 + index % 3),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.solver_problem_label, index + 1),
                style = MaterialTheme.typography.labelMedium,
                color = BrandColors.Violet400,
            )
            if (problem.statement.isNotBlank()) {
                Text(
                    text = problem.statement,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (problem.answer.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.solver_answer_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = problem.answer,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            if (problem.working.isNotBlank()) {
                Text(
                    text = stringResource(R.string.solver_working_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = problem.working,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

@Composable
private fun FlashcardPreview(card: Flashcard, index: Int) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .enterAnimation(2 + index % 3),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text = card.front.plainText, style = MaterialTheme.typography.titleSmall)
            Text(
                text = card.back.plainText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuotaBlockedStep(
    state: SolverUiState.QuotaBlocked,
    onDismiss: () -> Unit,
    onUpgrade: () -> Unit,
    onEarnScans: () -> Unit,
) {
    // The only place the pitch can work: name the limit that ran out, when it resets, and the
    // one thing that removes it. "Dismiss" alone left the student with no way forward.
    val resetsAt = remember(state.resetsAtEpochMillis) {
        java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
            .withLocale(java.util.Locale.getDefault())
            .format(
                java.time.Instant.ofEpochMilli(state.resetsAtEpochMillis)
                    .atZone(java.time.ZoneId.systemDefault()),
            )
    }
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
            text = stringResource(R.string.error_quota_body, state.limit, resetsAt),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        // Earning a scan is the faster way out, so it comes before the paid one — and Premium
        // stays right below it, so ads are never the only option.
        OutlinedButton(
            onClick = onEarnScans,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                Icons.Outlined.PlayCircle,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.solver_earn_scans))
        }
        GradientButton(
            text = stringResource(R.string.solver_go_premium),
            icon = Icons.Outlined.WorkspacePremium,
            onClick = onUpgrade,
        )
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.solver_dismiss)) }
    }
}

@Composable
private fun FailedStep(
    state: SolverUiState.Failed,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp),
        )
        Text(
            text = stringResource(
                when {
                    state.photoFailed -> R.string.solver_photo_failed_title
                    state.tooLittleText -> R.string.solver_too_little
                    else -> R.string.solver_failed_title
                },
            ),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(
                if (state.photoFailed) R.string.solver_photo_failed_body else R.string.solver_failed_body,
            ),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        if (state.retryable) {
            GradientButton(text = stringResource(R.string.error_retry), onClick = onRetry)
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.solver_dismiss)) }
    }
}

/** Matches the ViewModel's minimum; kept in one place so the button and the guard agree. */
private const val MIN_QUESTION_CHARS = 2
