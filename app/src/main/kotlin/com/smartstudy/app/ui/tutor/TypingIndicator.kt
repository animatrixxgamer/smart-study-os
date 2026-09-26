package com.smartstudy.app.ui.tutor

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/**
 * "AI is typing…" bubble for the tutor chat: three dots bouncing up and down
 * in a staggered sequence for as long as this composable stays in
 * composition — remove it from the tree (e.g. behind `if (busy)`) to stop.
 *
 * Each dot owns its own animateFloat with a staggered start offset, so the
 * three dots stay perpetually out of phase.
 */

private const val DOT_STAGGER_MS = 150
private const val DOT_BOUNCE_MS = 300
private const val DOT_BOUNCE_HEIGHT_DP = 6f

@Composable
fun TypingIndicator(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(
                RoundedCornerShape(
                    topStart = 4.dp,
                    topEnd = 20.dp,
                    bottomEnd = 20.dp,
                    bottomStart = 20.dp,
                ),
            )
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { index ->
            BouncingDot(staggerMs = index * DOT_STAGGER_MS)
        }
    }
}

/**
 * A single bouncing dot inside [TypingIndicator]. Not public API.
 *
 * @param staggerMs how far into the loop this dot's bounce starts, so the
 *   three dots read as a wave rather than moving in unison.
 */
@Composable
private fun BouncingDot(staggerMs: Int) {
    val infiniteTransition = rememberInfiniteTransition(label = "typing_dot_transition")
    val offsetY by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = -DOT_BOUNCE_HEIGHT_DP,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = DOT_BOUNCE_MS, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
            initialStartOffset = StartOffset(staggerMs),
        ),
        label = "typing_dot_offset",
    )

    Box(
        modifier = Modifier
            .offset(y = offsetY.dp)
            .size(7.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurfaceVariant),
    )
}
