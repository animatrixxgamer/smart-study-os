package com.smartstudy.app.ui.tutor

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.delay

/**
 * Reveals [text] word by word at a fixed pace — a lightweight "streaming
 * response" effect for tutor messages that arrive all at once but should read
 * as if they're being typed out. Restarts if [text] changes (a new message
 * bound to the same composable slot).
 *
 * @param wordsPerSecond how many words appear per second (default 8, i.e. one
 *   new word roughly every 125ms).
 */
@Composable
fun WordByWordReveal(
    text: String,
    modifier: Modifier = Modifier,
    wordsPerSecond: Int = 8,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
) {
    val words = remember(text) { text.split(" ").filter { it.isNotEmpty() } }
    var visibleWordCount by remember(text) { mutableIntStateOf(0) }

    LaunchedEffect(text, wordsPerSecond) {
        visibleWordCount = 0
        val delayPerWordMs = (1000L / wordsPerSecond.coerceAtLeast(1)).coerceAtLeast(1L)
        for (index in words.indices) {
            visibleWordCount = index + 1
            delay(delayPerWordMs)
        }
    }

    Text(
        text = words.take(visibleWordCount).joinToString(" "),
        modifier = modifier,
        style = style,
        color = color,
    )
}
