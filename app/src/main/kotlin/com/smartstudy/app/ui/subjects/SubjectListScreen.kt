package com.smartstudy.app.ui.subjects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.SmartStudyTheme
import com.smartstudy.app.ui.ads.AdSlot
import com.smartstudy.core.ads.AdPlacement

/**
 * Subjects.
 *
 * ### The ad placement is a *list item*, not a floating overlay
 * `SUBJECT_LIST_FOOTER_BANNER` renders as the last item of the list rather than a sticky footer, so
 * it scrolls away with the content, never covers a subject name, and cannot be mistaken for a
 * subject itself. It also inherits the list's insets for free.
 *
 * ### States
 * Loading (first load), Empty (first run, with a path to scan), Content, Failed (retry).
 * A student with no subjects is the most likely first-run state, so it is designed rather than
 * treated as an edge case.
 */
@Composable
fun SubjectListRoute(onScanClick: () -> Unit) {
    // M2: wired to `SubjectListViewModel` over `ContentDao.observeSubjects()`.
    SubjectListScreen(state = SubjectListState.Loading, onScanClick = onScanClick, onRetry = {})
}

sealed interface SubjectListState {
    data object Loading : SubjectListState
    data object Empty : SubjectListState
    data class Content(val subjects: List<SubjectRow>) : SubjectListState
    data class Failed(val retryable: Boolean) : SubjectListState
}

data class SubjectRow(val id: String, val name: String, val materialCount: Int, val dueCards: Int)

@Composable
fun SubjectListScreen(
    state: SubjectListState,
    onScanClick: () -> Unit,
    onRetry: () -> Unit,
    onSubjectClick: (String) -> Unit = {},
) {
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.subjects_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 24.dp).semantics { heading() },
        )

        when (state) {
            SubjectListState.Loading -> CircularProgressIndicator()

            SubjectListState.Empty -> {
                Text(stringResource(R.string.subjects_empty_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.subjects_empty_body), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = onScanClick, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.dashboard_solver_cta))
                }
            }

            is SubjectListState.Failed -> {
                Text(stringResource(R.string.error_provider_title), style = MaterialTheme.typography.titleMedium)
                if (state.retryable) {
                    Button(onClick = onRetry) { Text(stringResource(R.string.error_retry)) }
                }
            }

            is SubjectListState.Content -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.subjects, key = { it.id }) { subject ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(subject.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(R.string.subjects_material_count, subject.materialCount),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                pluralStringResource(R.plurals.review_remaining, subject.dueCards, subject.dueCards),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                item(key = "subject_list_footer_ad") {
                    // Policy-checked: renders nothing for premium students or while consent is
                    // unresolved, and is refused outright if someone renames this to a study surface.
                    AdSlot(placement = AdPlacement.SUBJECT_LIST_FOOTER_BANNER)
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SubjectListEmptyPreview() {
    SmartStudyTheme { SubjectListScreen(SubjectListState.Empty, onScanClick = {}, onRetry = {}) }
}

@Preview(showBackground = true)
@Composable
private fun SubjectListContentPreview() {
    SmartStudyTheme {
        SubjectListScreen(
            state = SubjectListState.Content(
                listOf(
                    SubjectRow("1", "Biology", materialCount = 4, dueCards = 12),
                    SubjectRow("2", "Linear algebra", materialCount = 2, dueCards = 3),
                ),
            ),
            onScanClick = {},
            onRetry = {},
        )
    }
}
