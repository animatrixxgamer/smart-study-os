package com.smartstudy.app.ui.legal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.smartstudy.app.R
import com.smartstudy.app.ui.about.openInCustomTab

/**
 * Hosted legal documents (GitHub Pages). Single source of truth: every screen that links
 * the privacy policy or terms must use these constants, so a URL change is one edit.
 *
 * Play requires both documents to exist and be linked from inside the app — if these 404,
 * fix the GitHub Pages site before uploading a build.
 */
const val PRIVACY_URL: String = "https://animatrixxgamer.github.io/retain-privacy/"
const val TERMS_URL: String = "https://animatrixxgamer.github.io/retain-privacy/terms.html"

/**
 * "Privacy Policy · Terms" as inline tappable text — small enough to sit inside a consent
 * sentence. Opens Chrome Custom Tabs via [openInCustomTab] (falls back to the browser).
 */
@Composable
fun InlineLegalLinks(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val separatorColor = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.about_privacy),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickable(
                onClickLabel = stringResource(R.string.about_privacy),
            ) { openInCustomTab(context, PRIVACY_URL) },
        )
        Text(
            text = " · ",
            style = MaterialTheme.typography.bodySmall,
            color = separatorColor,
        )
        Text(
            text = stringResource(R.string.about_terms),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickable(
                onClickLabel = stringResource(R.string.about_terms),
            ) { openInCustomTab(context, TERMS_URL) },
        )
    }
}
