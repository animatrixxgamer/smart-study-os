package com.smartstudy.app.ui.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.smartstudy.app.R

/**
 * What the account sheet can do; every action is a one-shot callback, state stays upstream.
 */
data class AccountSheetActions(
    val onSignOut: () -> Unit = {},
    val onClearChatHistory: () -> Unit = {},
    val onSimulatePremiumChanged: (Boolean) -> Unit = {},
    val onDeleteAccount: () -> Unit = {},
    /** Country is a suggestion source for exams, never a lock on features. */
    val onCountryChanged: (String) -> Unit = {},
    val onExamBoardChanged: (String?) -> Unit = {},
)

/**
 * Account sheet: identity, local-data controls, and (debug builds only) a Premium simulator.
 *
 * "Simulate Premium" exists so the premium UI can be tested without Play Console setup: it
 * caches a local premium entitlement snapshot exactly like a server-verified purchase would,
 * and the toggle off removes it. Compiled out of release UI (`isDebug` is passed, not read
 * from BuildConfig here, so previews can exercise both variants).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSheet(
    visible: Boolean,
    isDebug: Boolean,
    simulatePremium: Boolean,
    signedInName: String?,
    region: com.smartstudy.app.data.region.RegionSelection? = null,
    onDismiss: () -> Unit,
    actions: AccountSheetActions,
) {
    if (!visible) return

    var showRegionDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = signedInName ?: stringResource(R.string.account_signed_out_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.account_sheet_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
            )

            // Country / target exam: the one preference that changes what the app suggests
            // (WAEC, NECO, JAMB, WASSCE, KCSE, SAT…). Editable any time, not just at sign-up.
            SheetAction(
                icon = Icons.Outlined.Public,
                title = stringResource(
                    R.string.account_region,
                    region?.country?.name ?: stringResource(R.string.region_none),
                ),
                subtitle = region?.board?.name
                    ?: stringResource(R.string.account_region_body),
                destructive = false,
                onClick = { showRegionDialog = true },
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

            SheetAction(
                icon = Icons.Outlined.DeleteSweep,
                title = stringResource(R.string.account_clear_chat),
                subtitle = stringResource(R.string.account_clear_chat_body),
                destructive = true,
                onClick = {
                    onDismiss()
                    actions.onClearChatHistory()
                },
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

            SheetAction(
                icon = Icons.Outlined.Logout,
                title = stringResource(R.string.auth_sign_out),
                subtitle = stringResource(R.string.account_sign_out_body),
                destructive = true,
                onClick = {
                    onDismiss()
                    actions.onSignOut()
                },
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

            // Play policy: an app with account creation must offer in-app account deletion.
            SheetAction(
                icon = Icons.Outlined.DeleteForever,
                title = stringResource(R.string.account_delete_title),
                subtitle = stringResource(R.string.account_delete_body),
                destructive = true,
                onClick = {
                    onDismiss()
                    actions.onDeleteAccount()
                },
            )

            if (showRegionDialog) {
                RegionDialog(
                    initial = region,
                    onDismiss = { showRegionDialog = false },
                    onCountryChanged = actions.onCountryChanged,
                    onExamBoardChanged = actions.onExamBoardChanged,
                )
            }

            if (isDebug) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { actions.onSimulatePremiumChanged(!simulatePremium) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.WorkspacePremium,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.account_simulate_premium),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(R.string.account_simulate_premium_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = simulatePremium, onCheckedChange = actions.onSimulatePremiumChanged)
                }
            }
        }
    }
}

/**
 * Country + exam picker. Country first, because a board belongs to exactly one country: picking
 * Ghana drops a previously selected WAEC so the list can never show a mismatched pair.
 */
@Composable
private fun RegionDialog(
    initial: com.smartstudy.app.data.region.RegionSelection?,
    onDismiss: () -> Unit,
    onCountryChanged: (String) -> Unit,
    onExamBoardChanged: (String?) -> Unit,
) {
    var country by remember(initial?.country?.code) {
        mutableStateOf(initial?.country ?: com.smartstudy.app.data.region.Regions.DEFAULT)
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
                com.smartstudy.app.data.region.Regions.COUNTRIES.forEach { candidate ->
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

@Composable
private fun SheetAction(
    icon: ImageVector,
    title: String,
    subtitle: String,
    destructive: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
