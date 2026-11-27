package com.smartstudy.app.ui.auth

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
import com.smartstudy.app.data.auth.AuthErrorKey
import com.smartstudy.app.data.auth.AuthEvent
import com.smartstudy.app.ui.animation.shakeOnError
import com.smartstudy.app.ui.legal.InlineLegalLinks
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.SmartStudyTheme

/**
 * Mandatory sign-in gate, shown after the carousel and before the main app.
 *
 * Two paths in: Google (Credential Manager, already wired) or email + password (Firebase
 * Auth). Every Firebase failure maps to one of four honest, localized messages —
 * email-in-use, wrong password, weak password, network — so the student always knows what to
 * do next. "Forgot password" sends a Firebase reset email; a dialog confirms it either way
 * (never confirm whether an account exists).
 */
@Composable
fun AuthRoute(
    viewModel: AuthViewModel,
    onSignedIn: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.signedIn) {
        if (state.signedIn) onSignedIn()
    }

    AuthScreen(
        state = state,
        onGoogleSignIn = viewModel::signInWithGoogle,
        onEmailSignIn = viewModel::signInWithEmail,
        onEmailSignUp = viewModel::signUpWithEmail,
        onForgotPassword = viewModel::sendPasswordReset,
        onDismissResetDialog = viewModel::consumeResetSent,
        onCountryChange = viewModel::chooseCountry,
    )
}

@Composable
fun AuthScreen(
    state: AuthUiState,
    onGoogleSignIn: () -> Unit,
    onEmailSignIn: (String, String) -> Unit,
    onEmailSignUp: (String, String) -> Unit,
    onForgotPassword: (String) -> Unit,
    onDismissResetDialog: () -> Unit = {},
    onCountryChange: (String) -> Unit = {},
) {
    var isSignUp by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var showCountryDialog by rememberSaveable { mutableStateOf(false) }

    var showResetDialog by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.resetEmailSent) {
        if (state.resetEmailSent) {
            showResetDialog = true
            onDismissResetDialog()
        }
    }

    // One-shot event surface. The error is intentionally STICKY: it renders until the next
    // attempt starts (each entry point clears `transientEvent` when it flips `busy`), so the
    // student can actually read it — no one-frame flash.
    val eventMessage = when (val event = state.transientEvent) {
        is AuthEvent.Error -> errorMessageRes(event.key)
        // "Not configured in this build" is not a failed attempt: say so plainly.
        is AuthEvent.Unavailable -> R.string.auth_sign_in_unavailable
        else -> null
    }
    // Version-counter shake trigger: an error has a distinct instance each time, so every
    // failure replays the horizontal shake even if the message text repeats.
    var shakeVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.transientEvent) {
        val event = state.transientEvent
        if (event is AuthEvent.Error || event is AuthEvent.Unavailable) shakeVersion++
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.AccountCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(64.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.auth_gate_title),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.auth_gate_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))

        GradientButton(
            text = stringResource(R.string.auth_sign_in_button),
            // Account icon, not an envelope: the button signs in with Google, not by email.
            icon = Icons.Outlined.AccountCircle,
            onClick = onGoogleSignIn,
            enabled = !state.busy,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("auth_google"),
        )

        // Country at registration: it only drives which national exams we suggest later.
        TextButton(
            onClick = { showCountryDialog = true },
            modifier = Modifier.testTag("auth_country"),
        ) {
            Text(
                text = stringResource(R.string.auth_country_label) + ": " + state.country.name,
                fontWeight = FontWeight.Medium,
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.auth_gate_or_email),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text(stringResource(R.string.auth_gate_email_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("auth_email"),
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(stringResource(R.string.auth_gate_password_label)) },
            singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("auth_password"),
        )

        eventMessage?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .shakeOnError(trigger = shakeVersion % 2 == 0)
                    .testTag("auth_error"),
            )
        }

        Spacer(Modifier.height(16.dp))
        GradientButton(
            text = stringResource(
                when {
                    state.busy -> R.string.auth_signing_in
                    isSignUp -> R.string.auth_gate_sign_up_cta
                    else -> R.string.auth_gate_sign_in_cta
                },
            ),
            onClick = {
                if (isSignUp) onEmailSignUp(email, password) else onEmailSignIn(email, password)
            },
            enabled = !state.busy && email.isNotBlank() && password.length >= 6,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("auth_email_submit"),
        )

        if (!isSignUp) {
            TextButton(onClick = { showResetDialog = true }) {
                Text(stringResource(R.string.auth_gate_forgot_password))
            }
        }

        TextButton(onClick = { isSignUp = !isSignUp }) {
            Text(
                text = stringResource(
                    if (isSignUp) R.string.auth_gate_have_account else R.string.auth_gate_new_here,
                ),
                fontWeight = FontWeight.Medium,
            )
        }

        // Consent line (applies to Google sign-in too, not just email sign-up).
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.auth_consent_prefix),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        InlineLegalLinks()

        if (state.busy && eventMessage == null) {
            Spacer(Modifier.height(8.dp))
            CircularProgressIndicator(modifier = Modifier.size(28.dp))
        }
    }

    if (showCountryDialog) {
        AlertDialog(
            onDismissRequest = { showCountryDialog = false },
            title = { Text(stringResource(R.string.auth_country_title)) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    com.smartstudy.app.data.region.Regions.COUNTRIES.forEach { country ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onCountryChange(country.code)
                                    showCountryDialog = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = country.code == state.country.code,
                                onClick = {
                                    onCountryChange(country.code)
                                    showCountryDialog = false
                                },
                            )
                            Text(
                                text = country.name,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCountryDialog = false }) {
                    Text(stringResource(R.string.ads_rewarded_dismiss))
                }
            },
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.auth_gate_reset_sent_title)) },
            text = { Text(stringResource(R.string.auth_gate_reset_sent_body, email)) },
            confirmButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.ads_rewarded_dismiss))
                }
            },
        )
    }
}

/** Maps Firebase error keys to the friendly, localized messages (+generic fallback). */
private fun errorMessageRes(key: AuthErrorKey?): Int = when (key) {
    AuthErrorKey.EMAIL_IN_USE -> R.string.auth_error_email_in_use
    AuthErrorKey.WRONG_PASSWORD -> R.string.auth_error_wrong_password
    AuthErrorKey.WEAK_PASSWORD -> R.string.auth_error_weak_password
    AuthErrorKey.NETWORK -> R.string.auth_error_network
    AuthErrorKey.MALFORMED_EMAIL -> R.string.auth_error_malformed_email
    AuthErrorKey.PROVIDER_DISABLED -> R.string.auth_error_provider_disabled
    null -> R.string.auth_error
}

@Preview(showBackground = true)
@Composable
private fun AuthScreenPreview() {
    SmartStudyTheme {
        AuthScreen(
            state = AuthUiState(),
            onGoogleSignIn = {},
            onEmailSignIn = { _, _ -> },
            onEmailSignUp = { _, _ -> },
            onForgotPassword = {},
        )
    }
}
