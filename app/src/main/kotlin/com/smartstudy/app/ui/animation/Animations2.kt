package com.smartstudy.app.ui.animation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.random.Random

/**
 * Quiz-style interaction animations: correct/wrong answer feedback, celebratory
 * confetti, inline "thinking" dots, list entrances, and a branded pull-to-refresh.
 * Built only on androidx.compose.animation / foundation / material3 — no libraries.
 */

// ---------------------------------------------------------------------
// successCheck
// ---------------------------------------------------------------------

/**
 * Animated checkmark for a correct answer. Fades/scales in via
 * [AnimatedVisibility]; the stroke draws progressively via [PathMeasure]
 * over ~400ms, restarting whenever [visible] becomes true.
 *
 * @param size width/height of the checkmark's drawing area.
 * @param color stroke color; defaults to a success green.
 */
@Composable
fun successCheck(
    visible: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    color: Color = Color(0xFF2E7D32),
    strokeWidth: Dp = 4.dp,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(150)) +
            scaleIn(initialScale = 0.7f, animationSpec = tween(150)),
        exit = fadeOut(animationSpec = tween(150)),
        modifier = modifier,
    ) {
        val progress = remember { Animatable(0f) }

        LaunchedEffect(visible) {
            if (visible) {
                progress.snapTo(0f)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
                )
            }
        }

        Canvas(modifier = Modifier.size(size)) {
            val checkPath = buildCheckPath(this.size.width, this.size.height)
            val measure = PathMeasure().apply { setPath(checkPath, false) }
            val destination = Path()
            measure.getSegment(
                startDistance = 0f,
                stopDistance = measure.length * progress.value,
                destination = destination,
                startWithMoveTo = true,
            )
            drawPath(
                path = destination,
                color = color,
                style = Stroke(
                    width = strokeWidth.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

/** Two-segment checkmark scaled to a [width] × [height] box. */
private fun buildCheckPath(width: Float, height: Float): Path = Path().apply {
    moveTo(width * 0.20f, height * 0.55f)
    lineTo(width * 0.42f, height * 0.75f)
    lineTo(width * 0.82f, height * 0.28f)
}

// ---------------------------------------------------------------------
// shakeOnError
// ---------------------------------------------------------------------

/**
 * Horizontal "wrong answer" shake: translationX of ±8dp, three peaks over
 * 350ms, settling back to zero. Replays whenever [trigger] changes — flip a
 * boolean on each wrong answer to replay it.
 */
fun Modifier.shakeOnError(trigger: Boolean): Modifier = composed {
    val offsetX = remember { Animatable(0f) }
    val density = LocalDensity.current
    val amplitudePx = with(density) { 8.dp.toPx() }

    LaunchedEffect(trigger) {
        offsetX.snapTo(0f)
        offsetX.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = 350
                0f at 0
                amplitudePx at 58 using FastOutSlowInEasing
                -amplitudePx at 175 using FastOutSlowInEasing
                amplitudePx at 292 using FastOutSlowInEasing
                0f at 350
            },
        )
    }

    this.graphicsLayer { translationX = offsetX.value }
}

// ---------------------------------------------------------------------
// confettiBurst
// ---------------------------------------------------------------------

/** One confetti piece's motion parameters, in fractions of the canvas size. */
private data class ConfettiParticle(
    val startX: Float,
    val xVelocityFraction: Float,
    val fallSpeedFraction: Float,
    val startRotationDeg: Float,
    val rotationSpeedDeg: Float,
    val sizePx: Float,
    val color: Color,
    val isCircle: Boolean,
)

/**
 * Full-screen confetti overlay for celebrations (level-up, streak milestones).
 * Pieces fall with random drift and spin, fading out over ~2 seconds. Keyed on
 * [seed]: changing it generates a fresh layout and replays the burst once. Does
 * not intercept touch — place as the topmost child of a Box over your content.
 *
 * @param particleCount number of confetti pieces to spawn.
 * @param colors palette pieces are randomly drawn from.
 */
@Composable
fun confettiBurst(
    seed: Int,
    modifier: Modifier = Modifier,
    particleCount: Int = 40,
    colors: List<Color> = listOf(
        Color(0xFFEF5350), Color(0xFFFFCA28), Color(0xFF66BB6A),
        Color(0xFF42A5F5), Color(0xFFAB47BC),
    ),
) {
    val progress = remember(seed) { Animatable(0f) }
    val particles = remember(seed) {
        val random = Random(seed)
        List(particleCount) {
            ConfettiParticle(
                startX = random.nextFloat(),
                xVelocityFraction = (random.nextFloat() - 0.5f) * 0.6f,
                fallSpeedFraction = 0.6f + random.nextFloat() * 0.5f,
                startRotationDeg = random.nextFloat() * 360f,
                rotationSpeedDeg = (random.nextFloat() - 0.5f) * 720f,
                sizePx = 6f + random.nextFloat() * 6f,
                color = colors[random.nextInt(colors.size)],
                isCircle = random.nextBoolean(),
            )
        }
    }

    LaunchedEffect(seed) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 2000, easing = LinearEasing),
        )
    }

    if (progress.value < 1f) {
        Canvas(modifier = modifier.fillMaxSize()) {
            val t = progress.value
            val alpha = (1f - t).coerceIn(0f, 1f)
            particles.forEach { p ->
                val cx = (p.startX + p.xVelocityFraction * t) * size.width
                val cy = (t * p.fallSpeedFraction) * size.height * 1.2f - size.height * 0.1f
                val rotation = p.startRotationDeg + p.rotationSpeedDeg * t
                rotate(degrees = rotation, pivot = Offset(cx, cy)) {
                    if (p.isCircle) {
                        drawCircle(
                            color = p.color.copy(alpha = alpha),
                            radius = p.sizePx / 2f,
                            center = Offset(cx, cy),
                        )
                    } else {
                        drawRect(
                            color = p.color.copy(alpha = alpha),
                            topLeft = Offset(cx - p.sizePx / 2f, cy - p.sizePx / 2f),
                            size = Size(p.sizePx, p.sizePx),
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// loadingDots
// ---------------------------------------------------------------------

/**
 * Three dots pulsing in scale (staggered 150ms), looping — an inline "AI is
 * thinking" indicator sized to sit inside a button. Defaults to the current
 * content color so it matches surrounding button text/icon color.
 */
@Composable
fun loadingDots(
    modifier: Modifier = Modifier,
    dotSize: Dp = 6.dp,
    spacing: Dp = 4.dp,
    color: Color = LocalContentColor.current,
) {
    val transition = rememberInfiniteTransition(label = "loadingDots")
    val scales = (0 until 3).map { index ->
        transition.animateFloat(
            initialValue = 0.6f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = 450,
                    delayMillis = index * 150,
                    easing = FastOutSlowInEasing,
                ),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "dot$index",
        )
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        scales.forEach { scale ->
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                    }
                    .background(color, CircleShape),
            )
        }
    }
}

// ---------------------------------------------------------------------
// pullToRefreshBrand
// ---------------------------------------------------------------------

/**
 * [PullToRefreshBox] preconfigured with a brand-colored indicator and a 300ms
 * settle rotation once a refresh completes. Supply [isRefreshing], [onRefresh]
 * and the scrollable [content].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun pullToRefreshBrand(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    brandColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()

    val settleRotation = remember { Animatable(0f) }
    var wasRefreshing by remember { mutableStateOf(isRefreshing) }
    LaunchedEffect(isRefreshing) {
        if (wasRefreshing && !isRefreshing) {
            settleRotation.snapTo(0f)
            settleRotation.animateTo(
                targetValue = 360f,
                animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
            )
        }
        wasRefreshing = isRefreshing
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = state,
        modifier = modifier,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer { rotationZ = settleRotation.value },
                containerColor = MaterialTheme.colorScheme.surface,
                color = brandColor,
            )
        },
        content = content,
    )
}

// ---------------------------------------------------------------------
// floatIn
// ---------------------------------------------------------------------

/**
 * List-item entrance: fades in while rising 12dp, staggered 45ms per [index]
 * so lists cascade in. Keyed on [index] — replays when the item is freshly
 * composed, not on plain recomposition.
 */
fun Modifier.floatIn(index: Int): Modifier = composed {
    val progress = remember(index) { Animatable(0f) }
    val density = LocalDensity.current

    LaunchedEffect(index) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = 300,
                delayMillis = index * 45,
                easing = FastOutSlowInEasing,
            ),
        )
    }

    this.graphicsLayer {
        alpha = progress.value
        translationY = with(density) { ((1f - progress.value) * 12f).dp.toPx() }
    }
}
