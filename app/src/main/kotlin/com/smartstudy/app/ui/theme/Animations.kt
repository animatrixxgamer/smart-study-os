package com.smartstudy.app.ui.theme

import androidx.compose.animation.core.EaseOutBack
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.smartstudy.app.ui.animation.LocalMotionEnabled
import kotlinx.coroutines.delay

/**
 * Entrance animation: fades and slides content up slightly on first composition. Used on every
 * screen so navigation feels alive without being slow — 350 ms, decelerating.
 */
fun Modifier.enterAnimation(index: Int = 0): Modifier = composed {
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        // Staggered by position in the layout, capped so deep lists do not feel sluggish.
        delay((index * 60L).coerceAtMost(240L))
        progress = 1f
    }
    val alpha = androidx.compose.animation.core.animateFloatAsState(
        targetValue = progress,
        animationSpec = tween(durationMillis = 350),
        label = "enterAlpha",
    )
    val translation = androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (progress == 1f) 0f else 1f,
        animationSpec = tween(durationMillis = 350, easing = EaseOutBack),
        label = "enterTranslation",
    )
    this
        .graphicsLayer {
            this.alpha = alpha.value
            this.translationY = 24f * translation.value
        }
}

/**
 * Animated count-up for dashboard numbers. Counts 0 → target with a decelerating curve, so a
 * big due-count feels like it lands. Screens expose the target to TalkBack as text — the
 * animation itself is hidden from semantics.
 *
 * Returns [target] immediately when motion is reduced (system animator scale off or the app's
 * reduce-motion setting on); the number is information, not decoration.
 */
@Composable
fun rememberCountUpValue(target: Int, durationMillis: Int = 700): Int {
    val motion = LocalMotionEnabled.current
    var progress by remember(target, motion) { mutableFloatStateOf(if (motion) 0f else 1f) }
    LaunchedEffect(target, motion) {
        if (!motion || target == 0) {
            progress = if (motion) 0f else 1f
            return@LaunchedEffect
        }
        val startTime = withFrameMillisSafe()
        val duration = durationMillis.toLong()
        while (true) {
            val elapsed = withFrameMillisSafe() - startTime
            val fraction = (elapsed.toFloat() / duration).coerceIn(0f, 1f)
            // Decelerate: fast start, gentle landing.
            progress = 1f - (1f - fraction) * (1f - fraction)
            if (fraction >= 1f) break
        }
    }
    return (target * progress).toInt()
}

private suspend fun withFrameMillisSafe(): Long =
    androidx.compose.runtime.withFrameMillis { it }

/**
 * Animated progress bar for quota / session progress. Animates from the previous value to the
 * new one with a spring, so quota changes slide instead of jumping.
 */
@Composable
fun QuotaProgressBar(
    used: Int,
    limit: Int,
    modifier: Modifier = Modifier,
    barColor: Color = SemanticTheme.colors.ratingGood,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val fraction = if (limit <= 0) 0f else (used.toFloat() / limit).coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = fraction,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
        label = "quotaProgress",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(trackColor),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animated)
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(barColor),
        )
    }
}

/**
 * Shimmer placeholder for loading states. A translucent highlight sweeps across a neutral block;
 * used instead of spinners so the final layout is already in place while data loads.
 */
@Composable
fun ShimmerBox(modifier: Modifier = Modifier, cornerRadius: Int = 16) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val shimmerProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerProgress",
    )
    val base = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlight = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(base, highlight, base),
                    start = Offset(shimmerProgress * 1200f - 600f, 0f),
                    end = Offset(shimmerProgress * 1200f, 80f),
                ),
            ),
    )
}

/**
 * Standard screen transition: subtle slide up + fade. Applied per-content via
 * [androidx.compose.animation.AnimatedContent] in screens; kept in one place so every screen
 * transitions identically.
 */
object MotionDurations {
    const val fast = 200
    const val normal = 300
    const val slow = 500
}
