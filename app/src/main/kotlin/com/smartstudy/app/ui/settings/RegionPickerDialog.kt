package com.smartstudy.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.smartstudy.app.R
import com.smartstudy.app.data.region.RegionSelection
import com.smartstudy.app.data.region.Regions

/**
 * Country + target exam picker, shared by the account sheet and Settings.
 *
 * Country first, because a board belongs to exactly one country: picking Ghana drops a
 * previously selected WAEC so the list can never show a mismatched pair.
 */
@Composable
fun RegionPickerDialog(
    initial: RegionSelection?,
    onDismiss: () -> Unit,
    onCountryChanged: (String) -> Unit,
    onExamBoardChanged: (String?) -> Unit,
) {
    var country by remember(initial?.country?.code) {
        mutableStateOf(initial?.country ?: Regions.DEFAULT)
    }
    var boardId by remember(initial?.board?.id) { mutableStateOf(initial?.board?.id) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.region_dialog_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = stringResource(R.string.region_dialog_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Text(
                    text = stringResource(R.string.region_country),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Regions.COUNTRIES.forEach { candidate ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                country = candidate
                                boardId = null
                                onCountryChanged(candidate.code)
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = candidate.code == country.code,
                            onClick = {
                                country = candidate
                                boardId = null
                                onCountryChanged(candidate.code)
                            },
                        )
                        Text(candidate.name, modifier = Modifier.padding(start = 8.dp))
                    }
                }

                if (country.boards.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.region_exam),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                    )
                    country.boards.forEach { board ->
                        FilterChip(
                            selected = board.id == boardId,
                            onClick = {
                                val next = if (boardId == board.id) null else board.id
                                boardId = next
                                onExamBoardChanged(next)
                            },
                            label = { Text(board.name) },
                            modifier = Modifier.padding(vertical = 3.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.region_done)) }
        },
    )
}
