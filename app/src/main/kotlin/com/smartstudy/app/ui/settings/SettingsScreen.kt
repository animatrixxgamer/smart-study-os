package com.smartstudy.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.R
import com.smartstudy.app.data.region.RegionSelection
import com.smartstudy.app.data.settings.AppPalette
import com.smartstudy.app.data.settings.AppSettings
import com.smartstudy.app.data.settings.ThemeMode
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.enterAnimation

/** Swatch colour per palette — display only; the real scheme lives in `Theme.kt`. */
private fun swatch(palette: AppPalette): Color = when (palette) {
    AppPalette.VIOLET -> Color(0xFF7C5CFF)
    AppPalette.AQUA -> Color(0xFF00A896)
    AppPalette.SUNSET -> Color(0xFFF76707)
    AppPalette.FOREST -> Color(0xFF2F9E5F)
    AppPalette.ROSE -> Color(0xFFD6336C)
}

private fun paletteLabel(palette: AppPalette): Int = when (palette) {
    AppPalette.VIOLET -> R.string.palette_violet
    AppPalette.AQUA -> R.string.palette_aqua
    AppPalette.SUNSET -> R.string.palette_sunset
    AppPalette.FOREST -> R.string.palette_forest
    AppPalette.ROSE -> R.string.palette_rose
}

@Composable
fun SettingsRoute(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val region by viewModel.region.collectAsStateWithLifecycle()
    SettingsScreen(
        settings = settings,
        region = region,
        onBack = onBack,
        onThemeModeChange = viewModel::setThemeMode,
        onPaletteChange = viewModel::setPalette,
        onReduceMotionChange = viewModel::setReduceMotion,
        onCountryChange = viewModel::setCountry,
        onExamBoardChange = viewModel::setExamBoard,
    )
}

/**
 * Settings.
 *
 * Appearance is the headline: theme mode, five accent palettes and a live preview that uses the
 * real `GradientButton`, so the choice is visible before leaving the screen. Country/exam is the
 * second card because it changes what the exam countdown suggests.
 */
@Composable
fun SettingsScreen(
    settings: AppSettings,
    region: RegionSelection?,
    onBack: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onPaletteChange: (AppPalette) -> Unit,
    onReduceMotionChange: (Boolean) -> Unit,
    onCountryChange: (String) -> Unit,
    onExamBoardChange: (String?) -> Unit,
) {
    var showRegionDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back")) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                )
            }
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .semantics { heading() },
            )
        }

        SettingsCard(title = stringResource(R.string.settings_appearance), icon = Icons.Outlined.Palette) {
            Text(
                text = stringResource(R.string.settings_theme),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = mode == settings.themeMode,
                        onClick = { onThemeModeChange(mode) },
                        label = {
                            Text(
                                stringResource(
                                    when (mode) {
                                        ThemeMode.SYSTEM -> R.string.settings_theme_system
                                        ThemeMode.LIGHT -> R.string.settings_theme_light
                                        ThemeMode.DARK -> R.string.settings_theme_dark
                                    },
                                ),
                            )
                        },
                        modifier = Modifier.testTag("theme_${mode.name.lowercase()}"),
                    )
                }
            }

            Spacer(Modifier.size(4.dp))
            Text(
                text = stringResource(R.string.settings_accent),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AppPalette.entries.forEach { palette ->
                    val selected = palette == settings.palette
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(swatch(palette))
                                .border(
                                    width = if (selected) 3.dp else 0.dp,
                                    color = if (selected) MaterialTheme.colorScheme.onSurface
                                    else Color.Transparent,
                                    shape = CircleShape,
                                )
                                .clickable { onPaletteChange(palette) }
                                .testTag("palette_${palette.name.lowercase()}"),
                        )
                        Text(
                            text = stringResource(paletteLabel(palette)),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.size(6.dp))
            // The whole row toggles, so the label is the switch's accessible name.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onReduceMotionChange(!settings.reduceMotion) }
                    .testTag("reduce_motion"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_reduce_motion),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(R.string.settings_reduce_motion_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.reduceMotion,
                    onCheckedChange = onReduceMotionChange,
                )
            }

            Spacer(Modifier.size(6.dp))
            // Live preview with real components, so "accent colour" is not an abstract promise.
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_preview),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(R.string.settings_preview_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    GradientButton(
                        text = stringResource(R.string.settings_preview_cta),
                        onClick = {},
                    )
                }
            }
        }

        SettingsCard(title = stringResource(R.string.settings_study), icon = Icons.Outlined.Public) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showRegionDialog = true }
                    .testTag("settings_region"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = region?.country?.name ?: stringResource(R.string.region_none),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = region?.board?.name ?: stringResource(R.string.account_region_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Text(
            text = stringResource(
                R.string.settings_version,
                com.smartstudy.app.BuildConfig.VERSION_NAME,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 24.dp),
        )
    }

    if (showRegionDialog) {
        RegionPickerDialog(
            initial = region,
            onDismiss = { showRegionDialog = false },
            onCountryChanged = onCountryChange,
            onExamBoardChanged = onExamBoardChange,
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .enterAnimation(0),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
            }
            content()
        }
    }
}
