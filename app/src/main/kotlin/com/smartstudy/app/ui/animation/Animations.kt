package com.smartstudy.app.ui.animation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * App-wide, reusable animation building blocks.
 *
 * Everything here is built on androidx.compose.animation(.core) only — no external
 * animation libraries. Convention: springs for anything that responds to user
 * interaction (press/release), tweens for entrance/exit and time-driven animations.
 */

// ---------------------------------------------------------------------------
// bounceClick()
// ---------------------------------------------------------------------------

/**
 * A tactile "press" affordance for tappable components (buttons, cards, list
 * rows). Scales the component down to 0.96 while pressed and springs back to
 * 1.0 with a slight overshoot on release.
 *
 * Place it BEFORE clip/background in a modifier chain so the whole visual
 * scales together:
 * ```
 * Modifier
 *     .weight(1f)
 *     .bounceClick { onRate(rating) }
 *     .clip(RoundedCornerShape(16.dp))
 *     .background(color)
 * ```
 *
 * @param onClick invoked on release, same as a normal click handler.
 * @param enableHaptic when true (default), fires a haptic pulse the moment the
 *   press begins.
 */
fun Modifier.bounceClick(
    enabled: Boolean = true,
    enableHaptic: Boolean = true,
    onClick: () -> Unit = {},
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.96f else 1f,
        // Medium bounce + low stiffness gives the "springs back with a slight
        // overshoot" feel on release.
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "bounceClickScale",
    )

    LaunchedEffect(isPressed) {
        if (isPressed && enabled && enableHaptic) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    this
        .scale(scale)
        .clickableNoIndication(interactionSource, enabled, onClick)
}

// ---------------------------------------------------------------------------
// pressable()
// ---------------------------------------------------------------------------

/**
 * A lighter-weight version of [bounceClick] for small elements like icon
 * buttons, badges, or tab items, where a full 0.96 scale reads as too heavy.
 *
 * @param scale the pressed-state scale target (default 0.98 — a subtler press
 *   than [bounceClick]'s default of 0.96).
 * @param onClick invoked on release.
 * @param enableHaptic when true (default), fires a light haptic pulse on
 *   press start.
 */
fun Modifier.pressable(
    scale: Float = 0.98f,
    enabled: Boolean = true,
    enableHaptic: Boolean = true,
    onClick: () -> Unit = {},
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current

    val animatedScale by animateFloatAsState(
        targetValue = if (isPressed && enabled) scale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "pressableScale",
    )

    LaunchedEffect(isPressed) {
        if (isPressed && enabled && enableHaptic) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    this
        .scale(animatedScale)
        .clickableNoIndication(interactionSource, enabled, onClick)
}

// ---------------------------------------------------------------------------
// shimmer()
// ---------------------------------------------------------------------------

/**
 * Paints a moving highlight gradient over the component, for skeleton loading
 * placeholders (e.g. a card or text line while content loads). Apply to a
 * fixed-size, clipped Box standing in for the real content:
 * ```
 * Box(
 *     modifier = Modifier
 *         .size(120.dp, 16.dp)
 *         .clip(RoundedCornerShape(4.dp))
 *         .shimmer()
 * )
 * ```
 *
 * @param baseColor the resting/background color of the shimmer band.
 * @param highlightColor the brighter color that sweeps across [baseColor].
 * @param durationMs how long one sweep takes, in milliseconds.
 */
fun Modifier.shimmer(
    baseColor: Color = Color(0xFFE5E5E5),
    highlightColor: Color = Color(0xFFFFFFFF),
    durationMs: Int = 1200,
): Modifier = composed {
    val transition = rememberInfiniteTransition(label = "shimmer_transition")
    val translateAnim by transition.animateFloat(
        initialValue = -1000f,
        targetValue = 1000f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer_translate",
    )

    val brush = Brush.linearGradient(
        colors = listOf(baseColor, highlightColor, baseColor),
        start = Offset(translateAnim - 300f, 0f),
        end = Offset(translateAnim, 0f),
    )

    background(brush)
}

// ---------------------------------------------------------------------------
// pulseOnce()
// ---------------------------------------------------------------------------

/**
 * Pulses the component's scale from 1.0 → 1.05 → 1.0 exactly once each time
 * [trigger] changes value. Useful for a one-shot "something happened" beat —
 * a level-up ring, a streak flame ticking up, a badge count incrementing.
 *
 * Flip a boolean in your state each time the event fires and pass it here —
 * every flip (true→false or false→true) plays one pulse.
 *
 * @param trigger any value change replays the pulse once.
 */
fun Modifier.pulseOnce(trigger: Boolean): Modifier = composed {
    val scale = remember { Animatable(1f) }

    LaunchedEffect(trigger) {
        scale.animateTo(
            targetValue = 1.05f,
            animationSpec = tween(150, easing = FastOutSlowInEasing),
        )
        scale.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow,
            ),
        )
    }

    this.scale(scale.value)
}

// ---------------------------------------------------------------------------
// slideInFromTop() / slideInFromBottom()
// ---------------------------------------------------------------------------

/**
 * Enter transition for [androidx.compose.animation.AnimatedVisibility]: slides
 * the content down from above the layout bounds while fading in. Intended for
 * top-anchored toasts/banners (e.g. "connection restored" pinned to the top).
 *
 * @param durationMs animation duration in milliseconds.
 */
fun slideInFromTop(durationMs: Int = 300): EnterTransition =
    slideInVertically(
        animationSpec = tween(durationMs, easing = FastOutSlowInEasing),
        initialOffsetY = { fullHeight -> -fullHeight },
    ) + fadeIn(animationSpec = tween(durationMs))

/**
 * Enter transition for [androidx.compose.animation.AnimatedVisibility]: slides
 * the content up from below the layout bounds while fading in. Intended for
 * bottom-anchored toasts/banners.
 *
 * @param durationMs animation duration in milliseconds.
 */
fun slideInFromBottom(durationMs: Int = 300): EnterTransition =
    slideInVertically(
        animationSpec = tween(durationMs, easing = FastOutSlowInEasing),
        initialOffsetY = { fullHeight -> fullHeight },
    ) + fadeIn(animationSpec = tween(durationMs))

// ---------------------------------------------------------------------------
// xpFloatUp()
// ---------------------------------------------------------------------------

/**
 * Shows a "+N XP" label that floats up 60dp and fades out over 900ms, then
 * calls [onFinished] so the caller can remove it from composition. Compose it
 * transiently — e.g. inside an `if (showXpGain)` block — anchored near where
 * the XP was earned.
 *
 * @param amount the XP value shown as "+<amount> XP".
 * @param onFinished invoked once the float-up + fade-out animation completes.
 */
@Composable
fun xpFloatUp(amount: Int, onFinished: () -> Unit) {
    val offsetY = remember { Animatable(0f) }
    val alpha = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        launch {
            offsetY.animateTo(
                targetValue = -60f,
                animationSpec = tween(900, easing = FastOutSlowInEasing),
            )
        }
        launch {
            alpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(900, easing = LinearEasing),
            )
        }
        delay(900)
        onFinished()
    }

    Text(
        text = "+$amount XP",
        color = Color(0xFFFFD700),
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .offset(y = offsetY.value.dp)
            .alpha(alpha.value),
    )
}

// ---------------------------------------------------------------------------
// Internal helpers
// ---------------------------------------------------------------------------

/**
 * `clickable` without the default ripple/indication, since [bounceClick] and
 * [pressable] provide their own visual feedback via scale and shouldn't also
 * draw a ripple on top.
 */
private fun Modifier.clickableNoIndication(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    this.then(
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick,
        ),
    )
}
