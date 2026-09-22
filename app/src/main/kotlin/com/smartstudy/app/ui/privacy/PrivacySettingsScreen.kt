package com.smartstudy.app.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.SmartStudyTheme
import com.smartstudy.app.ui.ads.AdsEnvironment
import com.smartstudy.core.ads.ConsentStatus
import com.smartstudy.core.model.PremiumFeature
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Privacy and ads.
 *
 * ### Why this screen is not optional
 * Two independent requirements converge here:
 *  1. **Legal/consent** — where ad personalisation requires consent, the publisher must provide a
 *     way to change that choice. `ConsentManager.isPrivacyOptionsRequired()` is the SDK's own signal
 *     and may become required for a user who previously had no choice to make. **Verify** the
 *     current requirement per region (EEA/UK/Switzerland and the growing set of US state laws).
 *  2. **Product honesty** — a study app that shows ads has to say plainly what the ad partner
 *     receives, especially since the alternative (Premium) is one tap away.
 *
 * The screen therefore states the *current* state in the student's terms ("ads are not tailored
 * using your advertising ID") rather than mirroring the SDK's enum names.
 */
sealed interface PrivacyUiState {
    /** Consent not yet decided: ads are off, which is what we tell the student. */
    data object NotDecided : PrivacyUiState
    data object Personalised : PrivacyUiState
    data object NonPersonalised : PrivacyUiState

    /** The SDK could not answer (no Play services, unusual device): be transparent about it. */
    data object Unavailable : PrivacyUiState
}

@HiltViewModel
class PrivacySettingsViewModel @Inject constructor(
    private val adsEnvironment: AdsEnvironment,
) : ViewModel() {

    private val _state = MutableStateFlow<PrivacyUiState>(PrivacyUiState.NotDecided)
    val state: StateFlow<PrivacyUiState> = _state.asStateFlow()

    private val _privacyOptionsRequired = MutableStateFlow(false)
    val privacyOptionsRequired: StateFlow<Boolean> = _privacyOptionsRequired.asStateFlow()

    private val _isPremium = MutableStateFlow(false)
    val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()

    fun load() {
        viewModelScope.launch {
            adsEnvironment.refresh()
            val current = adsEnvironment.state.value
            _state.value = when (current.consent) {
                ConsentStatus.OBTAINED -> PrivacyUiState.Personalised
                ConsentStatus.DENIED -> PrivacyUiState.NonPersonalised
                ConsentStatus.UNKNOWN -> PrivacyUiState.NotDecided
                ConsentStatus.FAILED -> PrivacyUiState.Unavailable
            }
            _isPremium.value = current.entitlement.has(PremiumFeature.REMOVE_ADS)
            _privacyOptionsRequired.value = adsEnvironment.isPrivacyOptionsRequired()
        }
    }

    /** Opens the SDK-managed consent form; the SDK owns the wording and the persistence. */
    fun openAdPrivacyOptions(activity: android.app.Activity) {
        viewModelScope.launch {
            adsEnvironment.refreshConsent(activity)
            load()
        }
    }
}

@Composable
fun PrivacySettingsRoute(
    onUpgrade: () -> Unit,
    onOpenPolicy: () -> Unit,
    viewModel: PrivacySettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val required by viewModel.privacyOptionsRequired.collectAsStateWithLifecycle()
    val isPremium by viewModel.isPremium.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? android.app.Activity

    androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.load() }

    PrivacySettingsScreen(
        state = state,
        privacyOptionsRequired = required,
        isPremium = isPremium,
        onOpenAdPrivacyOptions = { activity?.let(viewModel::openAdPrivacyOptions) },
        onUpgrade = onUpgrade,
        onOpenPolicy = onOpenPolicy,
    )
}

@Composable
fun PrivacySettingsScreen(
    state: PrivacyUiState,
    privacyOptionsRequired: Boolean,
    isPremium: Boolean,
    onOpenAdPrivacyOptions: () -> Unit,
    onUpgrade: () -> Unit,
    onOpenPolicy: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.privacy_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )

        if (!isPremium) {
            Text(
                stringResource(R.string.privacy_ads_intro),
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Text(
            text = stringResource(
                when (state) {
                    PrivacyUiState.Personalised -> R.string.privacy_ads_personalised
                    PrivacyUiState.NonPersonalised -> R.string.privacy_ads_non_personalised
                    PrivacyUiState.NotDecided -> R.string.privacy_ads_undecided
                    PrivacyUiState.Unavailable -> R.string.privacy_ads_unavailable
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("privacy_ad_state"),
        )

        // Always visible, not only when the SDK says it is required: the student should be able to
        // find this after changing their mind, and the requirement can change over time.
        OutlinedButton(
            onClick = onOpenAdPrivacyOptions,
            enabled = privacyOptionsRequired || state != PrivacyUiState.Unavailable,
            modifier = Modifier.fillMaxWidth().testTag("privacy_ad_options"),
        ) {
            Text(stringResource(R.string.privacy_ads_options_button))
        }

        Text(
            stringResource(R.string.privacy_ads_what_we_share),
            style = MaterialTheme.typography.bodySmall,
        )

        if (!isPremium) {
            Button(onClick = onUpgrade, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.privacy_remove_ads_cta))
            }
        }

        TextButton(onClick = onOpenPolicy) {
            Text(stringResource(R.string.privacy_learn_more))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PrivacySettingsPreview() {
    SmartStudyTheme {
        PrivacySettingsScreen(
            state = PrivacyUiState.Personalised,
            privacyOptionsRequired = true,
            isPremium = false,
            onOpenAdPrivacyOptions = {},
            onUpgrade = {},
            onOpenPolicy = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PrivacySettingsUndecidedPreview() {
    SmartStudyTheme {
        PrivacySettingsScreen(
            state = PrivacyUiState.NotDecided,
            privacyOptionsRequired = false,
            isPremium = false,
            onOpenAdPrivacyOptions = {},
            onUpgrade = {},
            onOpenPolicy = {},
        )
    }
}
