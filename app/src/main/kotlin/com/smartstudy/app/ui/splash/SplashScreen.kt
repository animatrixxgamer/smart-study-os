package com.smartstudy.app.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartstudy.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// NOTE: `animateFloat` (InfiniteTransition extension) is imported above via
// androidx.compose.animation.core.animateFloat.

// ---- Tunables -------------------------------------------------------------

private val GradientStart = Color(0xFF4F46E5) // indigo
private val GradientEnd = Color(0xFF7C3AED)   // purple

private const val LETTER_STAGGER_MS = 80
private const val LETTER_ANIM_MS = 420
private const val TAGLINE_START_DELAY_MS = 760   // after the last letter roughly settles
private const val TAGLINE_ANIM_MS = 500
private const val TOTAL_DURATION_MS = 1800L
private const val PULSE_PERIOD_MS = 1400

// ---------------------------------------------------------------------------

/**
 * Splash screen shown once on cold start, as the NavHost start destination.
 *
 * The brand letters fade+scale in staggered, the tagline follows, and the indigo→purple
 * gradient pulses underneath. The gradient itself provides the contrast for the white text,
 * so this works in light AND dark mode without theme branching. Calls [onFinished] after the
 * animation completes so the caller can navigate to the real start destination.
 *
 * Accessibility: motion runs only for the [TOTAL_DURATION_MS]; `contentDescription` on the
 * container is carried by the string resources below. All copy is localized.
 */
@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val appName = stringResource(com.smartstudy.app.R.string.splash_app_name)
    val tagline = stringResource(com.smartstudy.app.R.string.splash_tagline)

    // Pulsing background glow (theme-independent — the gradient provides contrast for the
    // white text in both light and dark mode).
    val infiniteTransition = rememberInfiniteTransition(label = "splash_pulse")
    val pulse by infiniteTransition.animateFloatPulse()

    val letters = remember(appName) { appName.toList() }
    val letterAnims = remember(appName) { letters.map { Animatable(0f) } }
    val taglineAnim = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        letterAnims.forEachIndexed { index, anim ->
            launch {
                delay(index * LETTER_STAGGER_MS.toLong())
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(LETTER_ANIM_MS, easing = FastOutSlowInEasing),
                )
            }
        }
        launch {
            delay(TAGLINE_START_DELAY_MS.toLong())
            taglineAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(TAGLINE_ANIM_MS, easing = FastOutSlowInEasing),
            )
        }
        delay(TOTAL_DURATION_MS)
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        GradientStart.copy(alpha = 0.85f + 0.15f * pulse),
                        GradientEnd.copy(alpha = 0.85f + 0.15f * pulse),
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(1000f, 1000f),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row {
                letters.forEachIndexed { index, char ->
                    val progress = letterAnims[index].value
                    Text(
                        text = char.toString(),
                        color = Color.White,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .alpha(progress)
                            .scale(0.5f + 0.5f * progress),
                    )
                }
            }
            Text(
                text = tagline,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(top = 12.dp)
                    .alpha(taglineAnim.value)
                    .scale(0.92f + 0.08f * taglineAnim.value),
            )
        }
    }
}

@Composable
private fun androidx.compose.animation.core.InfiniteTransition.animateFloatPulse() =
    animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(PULSE_PERIOD_MS, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse",
    )
