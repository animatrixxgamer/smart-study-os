package com.smartstudy.app.ui.exam

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartstudy.app.R
import com.smartstudy.app.data.exam.ExamTarget
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Exam Countdown Mode (the launch-plan differentiator): set a date and the dashboard shifts a
 * card into countdown framing with a daily target. The target scales with distance — plenty of
 * time means a maintenance dose; the final week ramps up.
 */
@Composable
fun ExamCountdownCard(
    exam: ExamTarget?,
    today: LocalDate,
    onSetExam: (String, LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    /** Country's papers (WAEC, NECO, JAMB, WASSCE, KCSE…), offered as name suggestions. */
    suggestions: List<String> = emptyList(),
) {
    var showDialog by remember { mutableStateOf(false) }

    if (exam == null) {
        Card(
            modifier = modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            onClick = { showDialog = true },
        ) {
            Row(
                Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    Icons.Outlined.Event,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = stringResource(R.string.exam_set_date),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        val days = exam.daysUntil(today)
        val dateText = exam.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        val countdown = when {
            days < 0 -> ""
            days == 0 -> stringResource(R.string.exam_today, exam.name)
            days == 1 -> stringResource(R.string.exam_tomorrow, exam.name)
            else -> stringResource(R.string.exam_days_left, exam.name, days)
        }
        val target = dailyTarget(days)
        Card(
            modifier = modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = if (days in 0..7) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
            ),
            onClick = { showDialog = true },
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        Icons.Outlined.Event,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = exam.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = dateText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (days >= 0) {
                    Text(
                        text = countdown,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.exam_daily_target, target),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(R.string.exam_change_date),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }

    if (showDialog) {
        ExamDatePickerDialog(
            suggestions = suggestions,
            onDismiss = { showDialog = false },
            onSave = { name, date ->
                onSetExam(name, date)
                showDialog = false
            },
        )
    }
}

/** Study-dose curve: gentle far out, heavy in the final week, focused on the day. */
internal fun dailyTarget(daysUntil: Int): Int = when {
    daysUntil < 0 -> 0
    daysUntil == 0 -> 30
    daysUntil <= 7 -> 60
    daysUntil <= 30 -> 40
    else -> 25
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExamDatePickerDialog(
    suggestions: List<String>,
    onDismiss: () -> Unit,
    onSave: (String, LocalDate) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val datePickerState = rememberDatePickerState(initialSelectedDateMillis = System.currentTimeMillis())
    val selectedDate = datePickerState.selectedDateMillis?.let { millis ->
        Instant.ofEpochMilli(millis).atZone(ZoneId.of("UTC")).toLocalDate()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.exam_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // One-tap national papers for the country picked at sign-up. Tapping fills the
                // name field; the student can still type any exam (mock, mid-term, JAMB retake).
                if (suggestions.isNotEmpty()) {
                    // Chunked rows rather than FlowRow: keeps this file free of experimental
                    // layout opt-ins and reads identically at phone widths.
                    suggestions.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { suggestion ->
                                androidx.compose.material3.FilterChip(
                                    selected = name == suggestion,
                                    onClick = { name = suggestion },
                                    label = { Text(suggestion) },
                                )
                            }
                        }
                    }
                }
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.exam_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                DatePicker(state = datePickerState, showModeToggle = false)
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && selectedDate != null,
                onClick = { selectedDate?.let { onSave(name.trim(), it) } },
            ) { Text(stringResource(R.string.exam_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.exam_cancel)) }
        },
    )
}
