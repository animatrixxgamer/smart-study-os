package com.smartstudy.app.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.BrandColors
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.enterAnimation
import com.smartstudy.app.ui.theme.heroGradientBrush
import com.smartstudy.app.ui.theme.SmartStudyTheme

/**
 * Learn-first onboarding — the Duolingo trick: deliver value before asking for commitment.
 * No registration, no permissions wall: one screen of copy, one big CTA into the scan flow.
 * The second state celebrates the first successful generation and hands off to Review.
 */
@Composable
fun OnboardingRoute(
    hasCompletedFirstScan: Boolean,
    onScanNow: () -> Unit,
    onSkip: () -> Unit,
    onStartReviewing: () -> Unit,
) {
    if (hasCompletedFirstScan) {
        FirstScanDoneScreen(onStartReviewing)
    } else {
        WelcomeScreen(onScanNow, onSkip)
    }
}

@Composable
private fun WelcomeScreen(onScanNow: () -> Unit, onSkip: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(heroGradientBrush())
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.DocumentScanner,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(44.dp)
                    .enterAnimation(0),
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.onboard_title),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .enterAnimation(1)
                .semantics { heading() },
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.onboard_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.enterAnimation(2),
        )
        Spacer(Modifier.height(32.dp))
        GradientButton(
            text = stringResource(R.string.onboard_cta),
            icon = Icons.Outlined.DocumentScanner,
            onClick = onScanNow,
            modifier = Modifier.enterAnimation(3),
        )
        TextButton(
            onClick = onSkip,
            modifier = Modifier
                .enterAnimation(4)
                .padding(top = 8.dp),
        ) {
            Text(stringResource(R.string.onboard_skip))
        }
    }
}

@Composable
private fun FirstScanDoneScreen(onStartReviewing: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(heroGradientBrush())
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Style,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(44.dp)
                    .enterAnimation(0),
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.onboard_first_done_title),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .enterAnimation(1)
                .semantics { heading() },
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.onboard_first_done_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.enterAnimation(2),
        )
        Spacer(Modifier.height(32.dp))
        GradientButton(
            text = stringResource(R.string.onboard_first_done_cta),
            icon = Icons.Outlined.Style,
            onClick = onStartReviewing,
            modifier = Modifier.enterAnimation(3),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingPreview() {
    SmartStudyTheme { OnboardingRoute(hasCompletedFirstScan = false, {}, {}, {}) }
}
