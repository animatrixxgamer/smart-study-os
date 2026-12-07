package com.smartstudy.app.ui.tutor

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import com.smartstudy.app.ui.animation.LocalMotionEnabled
import com.smartstudy.app.ui.animation.streamingCaret
import kotlinx.coroutines.delay

/**
 * Reveals [text] word by word at a fixed pace — a lightweight "streaming
 * response" effect for tutor messages that arrive all at once but should read
 * as if they're being typed out. Restarts if [text] changes (a new message
 * bound to the same composable slot).
 *
 * A thin caret trails the revealed text and stops on the last word. Under
 * reduced motion the whole answer appears at once and no caret is drawn.
 *
 * @param wordsPerSecond how many words appear per second (default 8, i.e. one
 *   new word roughly every 125ms).
 * @param onRevealTick called after each revealed word, so a chat list can keep
 *   itself pinned to the growing bubble.
 */
@Composable
fun WordByWordReveal(
    text: String,
    modifier: Modifier = Modifier,
    wordsPerSecond: Int = 8,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    onRevealTick: () -> Unit = {},
) {
    val motion = LocalMotionEnabled.current
    val words = remember(text) { text.split(" ").filter { it.isNotEmpty() } }
    var visibleWordCount by remember(text) { mutableIntStateOf(if (motion) 0 else words.size) }
    val tick by rememberUpdatedState(onRevealTick)

    LaunchedEffect(text, wordsPerSecond, motion) {
        if (!motion) {
            visibleWordCount = words.size
            return@LaunchedEffect
        }
        visibleWordCount = 0
        val delayPerWordMs = (1000L / wordsPerSecond.coerceAtLeast(1)).coerceAtLeast(1L)
        for (index in words.indices) {
            visibleWordCount = index + 1
            tick()
            delay(delayPerWordMs)
        }
    }

    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val caretColor = if (color == Color.Unspecified) LocalContentColor.current else color
    Text(
        text = words.take(visibleWordCount).joinToString(" "),
        modifier = modifier.streamingCaret(
            layout = { layout },
            streaming = motion && visibleWordCount < words.size,
            color = caretColor,
        ),
        style = style,
        color = color,
        onTextLayout = { layout = it },
    )
}
