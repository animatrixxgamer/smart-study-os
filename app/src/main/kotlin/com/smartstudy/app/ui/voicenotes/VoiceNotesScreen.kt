package com.smartstudy.app.ui.voicenotes

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.enterAnimation

/**
 * Voice Notes → Flashcards.
 *
 * One flow, three beats: record (live transcript grows), review/edit the dictated text, then
 * generate through the same grounded pipelines as every other capture path. Privacy note mirrors the solver's
 * screen: speech is transcribed on-device, nothing leaves the phone until Generate.
 */
@Composable
fun VoiceNotesRoute(
    onBack: () -> Unit,
    viewModel: VoiceNotesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> viewModel.onMicPermission(granted) }

    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        viewModel.onMicPermission(granted)
    }

    VoiceNotesScreen(
        state = state,
        onBack = onBack,
        onRequestMic = {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        },
        onStartRecording = viewModel::startRecording,
        onStopRecording = viewModel::stopRecording,
        onTranscriptChanged = viewModel::updateTranscript,
        onGenerate = viewModel::generate,
        onDismiss = viewModel::dismissResult,
        onDiscard = viewModel::discard,
    )
}

@Composable
fun VoiceNotesScreen(
    state: VoiceNotesUiState,
    onBack: () -> Unit,
    onRequestMic: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onTranscriptChanged: (String) -> Unit,
    onGenerate: () -> Unit,
    onDismiss: () -> Unit,
    onDiscard: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
            }
            Text(
                text = stringResource(R.string.voice_notes_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
        }

        when (state) {
            VoiceNotesUiState.Idle -> {
                Text(stringResource(R.string.voice_notes_intro))
                Button(onClick = onRequestMic, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.voice_notes_allow_mic))
                }
            }

            VoiceNotesUiState.MicDenied -> {
                Icon(
                    Icons.Outlined.MicOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(44.dp),
                )
                Text(stringResource(R.string.voice_notes_mic_denied))
                Button(onClick = onRequestMic, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.voice_notes_allow_mic))
                }
            }

            VoiceNotesUiState.Unsupported -> {
                Text(stringResource(R.string.voice_notes_unsupported))
            }

            is VoiceNotesUiState.Recording -> {
                Text(
                    text = stringResource(R.string.voice_notes_recording),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = state.partial.ifBlank { stringResource(R.string.voice_notes_speak_now) },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("voice_partial"),
                )
                if (state.transcriptText.isNotBlank()) {
                    Text(
                        text = state.transcriptText,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("voice_transcript"),
                    )
                }
                FilledIconButton(
                    onClick = onStopRecording,
                    modifier = Modifier
                        .size(72.dp)
                        .align(Alignment.CenterHorizontally)
                        .testTag("voice_stop"),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = stringResource(R.string.voice_notes_stop))
                }
            }

            is VoiceNotesUiState.Ready -> {
                state.noticeRes?.let { notice ->
                    Text(
                        text = stringResource(notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(stringResource(R.string.voice_notes_transcript_label))
                OutlinedTextField(
                    value = state.transcriptText,
                    onValueChange = onTranscriptChanged,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .testTag("voice_transcript_editor"),
                    placeholder = { Text(stringResource(R.string.voice_notes_transcript_hint)) },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledIconButton(
                        onClick = onStartRecording,
                        modifier = Modifier.size(56.dp).testTag("voice_record"),
                    ) {
                        Icon(Icons.Filled.Mic, contentDescription = stringResource(R.string.voice_notes_record_more))
                    }
                    GradientButton(
                        text = stringResource(R.string.voice_notes_generate),
                        onClick = onGenerate,
                        enabled = state.transcriptText.length >= MIN_VISIBLE_CHARS,
                        modifier = Modifier.weight(1f).testTag("voice_generate"),
                    )
                }
                if (state.transcriptText.isNotBlank()) {
                    TextButton(onClick = onDiscard) {
                        Text(stringResource(R.string.voice_notes_discard))
                    }
                }
            }

            VoiceNotesUiState.Generating -> {
                Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                Text(
                    text = stringResource(R.string.voice_notes_generating),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            is VoiceNotesUiState.Result -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.voice_notes_done_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(
                                R.string.voice_notes_done_body,
                                state.cards.size,
                                state.coveragePercent,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (state.note != null) {
                            Text(
                                text = state.note.title,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.voice_notes_done))
                }
            }

            is VoiceNotesUiState.Failed -> {
                Text(
                    text = stringResource(
                        if (state.tooLittleText) R.string.voice_notes_too_little else R.string.error_provider_title,
                    ),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (!state.tooLittleText) {
                    Text(
                        text = stringResource(R.string.error_provider_body),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.error_retry))
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private const val MIN_VISIBLE_CHARS = 40
