package com.smartstudy.app.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import com.smartstudy.app.R
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Dashboard level ring: level number centred in a progress arc that animates to the student's
 * real XP fraction. Exposed to TalkBack with the full state ("Level 3, 40 of 130 XP…").
 */
@Composable
fun LevelRing(
    level: Int,
    xpIntoLevel: Int,
    xpForNextLevel: Int,
    modifier: Modifier = Modifier,
    size: Int = 64,
) {
    val target = if (xpForNextLevel <= 0) 0f else xpIntoLevel.toFloat() / xpForNextLevel
    var started by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(level, xpIntoLevel) { started = 1f }
    val sweep by animateFloatAsState(
        targetValue = target * started,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
        label = "levelSweep",
    )
    val ringGradient = actionGradientBrush()
    // Composable-scope reads must happen outside the Canvas draw lambda (not @Composable).
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val description = stringResource(R.string.cd_level_ring, level, xpIntoLevel, xpForNextLevel)

    Box(modifier = modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = description },
        ) {
            val stroke = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
            val inset = stroke.width / 2 + 1.dp.toPx()
            val arcSize = this.size.width - inset * 2
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(arcSize, arcSize),
                style = stroke,
            )
            drawArc(
                brush = ringGradient,
                startAngle = -90f,
                sweepAngle = 360f * sweep.coerceIn(0f, 1f),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(arcSize, arcSize),
                style = stroke,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(R.string.xp_level_short, level),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * Transient "+10 XP" chip that floats up from the rating row after each graded card.
 * Purely decorative; hidden from semantics.
 */
@Composable
fun FloatingXpChip(xp: Int, modifier: Modifier = Modifier) {
    val offset = remember { Animatable(0f) }
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(xp) {
        offset.animateTo(-90f, tween(durationMillis = 900))
    }
    LaunchedEffect(xp) {
        delay(500)
        alpha.animateTo(0f, tween(durationMillis = 400))
    }
    Text(
        text = stringResource(R.string.xp_awarded, xp),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = SemanticTheme.colors.success,
        modifier = modifier
            .offset { IntOffset(0, offset.value.roundToInt()) }
            .alpha(alpha.value)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/**
 * Level-up celebration: a short confetti burst over a dimmed scrim, with the new level.
 * Auto-dismisses after ~2.6 s or on tap; the overlay ignores semantics (announced via
 * the overlay title instead).
 */
@Composable
fun LevelUpOverlay(newLevel: Int, onDismiss: () -> Unit) {
    LaunchedEffect(newLevel) {
        delay(2_600)
        onDismiss()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Confetti()
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.statusBarsPadding(),
        ) {
            Text(
                text = stringResource(R.string.xp_level_up_title, newLevel),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
            )
            Text(
                text = stringResource(R.string.xp_level_up_body),
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.85f),
            )
        }
    }
}

/** Lightweight confetti: ~40 falling particles, colour-spun once per burst. */
@Composable
private fun Confetti() {
    val colors = listOf(
        BrandColors.Violet400, BrandColors.Blue500, BrandColors.Amber,
        BrandColors.Green300, BrandColors.Coral300,
    )
    val particles = remember {
        List(40) { i ->
            ConfettiParticle(
                x = (i * 97 % 100) / 100f,
                startY = -((i * 53 % 100) / 100f),
                speed = 0.55f + (i * 31 % 45) / 100f,
                color = colors[i % colors.size],
                size = 5f + (i * 13 % 8),
                drift = ((i * 71 % 40) - 20) / 100f,
            )
        }
    }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1.6f, tween(durationMillis = 2_600, easing = LinearEasing))
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        val h = size.height
        val w = size.width
        particles.forEach { p ->
            val y = ((p.startY + progress.value * p.speed) % 1.6f) * h - h * 0.2f
            val x = (p.x + progress.value * p.drift).mod(1f) * w
            drawRoundRect(
                color = p.color,
                topLeft = Offset(x, y),
                size = androidx.compose.ui.geometry.Size(p.size.dp.toPx(), p.size.dp.toPx() * 0.6f),
            )
        }
    }
}

private data class ConfettiParticle(
    val x: Float,
    val startY: Float,
    val speed: Float,
    val color: Color,
    val size: Float,
    val drift: Float,
)
