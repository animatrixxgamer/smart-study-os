package com.smartstudy.app.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * A single dashboard stat: icon, animated number, label. The count-up animation is decorative
 * and hidden from TalkBack — the semantics always expose the final number.
 */
@Composable
fun StatCard(
    value: Int,
    label: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    suffix: String? = null,
    animateNumber: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val shown = if (animateNumber) rememberCountUpValue(value) else value
    val description = "$shown $label"
    StatCardShell(
        modifier = modifier
            // The count-up animation is decorative: TalkBack gets one clean, final description
            // instead of a stream of changing numbers.
            .clearAndSetSemantics { contentDescription = description }
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        accent = accent,
        icon = icon,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = shown.toString(),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (suffix != null) {
                Text(
                    text = suffix,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatCardShell(
    modifier: Modifier,
    accent: Color,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
        }
        content()
    }
}

/**
 * Primary call-to-action: brand gradient, full width, generous touch target (52 dp). Disabled
 * state drops the gradient for a flat neutral — the affordance loss is the point.
 */
@Composable
fun GradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    testTag: String? = null,
) {
    // Press feedback: the whole button springs down on touch and back on release — the
    // tactile "physical key" feel every polished app has. Disabled buttons stay still.
    val pressed = remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed.value) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "gradientButtonPress",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(26.dp))
            .background(
                brush = if (enabled) {
                    actionGradientBrush()
                } else {
                    SolidColor(MaterialTheme.colorScheme.surfaceContainerHigh)
                },
            )
            .clickable(enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = null) {
                pressed.value = true
                onClick()
            }
            .let { m -> testTag?.let { m.testTag(it) } ?: m },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    LaunchedEffect(pressed.value) {
        if (pressed.value) {
            kotlinx.coroutines.delay(120)
            pressed.value = false
        }
    }
}

/** Streak chip: flame + days, amber. Never shames — 0 days renders as "Start your streak". */
@Composable
fun StreakFlame(days: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text = "🔥", style = MaterialTheme.typography.titleMedium)
        Text(
            text = stringStreakLabel(days),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (days == 0) MaterialTheme.colorScheme.onSurfaceVariant else SemanticTheme.colors.streak,
        )
    }
}

@Composable
private fun stringStreakLabel(days: Int): String = if (days == 0) {
    androidx.compose.ui.res.stringResource(com.smartstudy.app.R.string.dashboard_streak_start, days)
} else {
    androidx.compose.ui.res.stringResource(com.smartstudy.app.R.string.dashboard_streak, days)
}

/** Section heading with the roomy top spacing a scrolling dashboard needs. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = modifier
            .padding(top = 8.dp)
            .semantics { heading() },
    )
}

/** Formats 0.0–1.0 coverage as a percentage without floating-point surprises. */
fun coveragePercent(coverage: Double): Int = (coverage * 100).roundToInt()
