package com.smartstudy.app.ui.animation

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import java.util.Locale

/*
 * LiveMotion.kt: motion driven by continuously changing app state.
 *
 * Everything here is built on androidx.compose.animation(.core) only. Motion reports state; it does
 * not decorate an idle screen. Springs are used for anything the finger causes, tweens for anything
 * the clock causes. Colours are always passed in (or default to MaterialTheme); the amber "warning"
 * step is a required parameter so callers hand in SemanticTheme.colors.streak and no raw colour is
 * ever hardcoded here.
 */

// region ---- Reduced motion ---------------------------------------------------------------------

/**
 * `true` when decorative / live motion is allowed. Default `true`.
 *
 * Provided once, near the root of the theme, by [ProvideMotion]. When `false`:
 * no infinite loops, no confetti, no count-ups, no word-by-word reveal (show the full text at once),
 * and timers still update but snap between ticks. Every composable in this file reads it, so screens
 * never re-implement the check.
 */
val LocalMotionEnabled = staticCompositionLocalOf { true }

/**
 * Reads `Settings.Global.ANIMATOR_DURATION_SCALE` and keeps it current while composed (a
 * [ContentObserver] is registered and unregistered with the composition). Motion is enabled when
 * either the system scale is not `0f` or [forceMotion] is true, **and** [inAppReduceMotion] is false.
 *
 * @param inAppReduceMotion the app's own "reduce motion" preference (OR'd with the system setting).
 * @param forceMotion in-app override that animates even when the system scale is `0f`.
 */
@Composable
fun rememberMotionEnabled(inAppReduceMotion: Boolean = false, forceMotion: Boolean = false): Boolean {
    val resolver = LocalContext.current.contentResolver
    fun systemAllows() =
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f

    var systemEnabled by remember(resolver) { mutableStateOf(systemAllows()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                systemEnabled = systemAllows()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return (forceMotion || systemEnabled) && !inAppReduceMotion
}

/**
 * `true` when the phone's own animator scale allows motion (ignores the in-app preference).
 * Used by Settings to show the system status. Keeps its own [ContentObserver].
 */
@Composable
fun rememberSystemAnimationsEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    fun systemAllows() =
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f

    var systemEnabled by remember(resolver) { mutableStateOf(systemAllows()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                systemEnabled = systemAllows()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return systemEnabled
}

/**
 * Provides [LocalMotionEnabled] and a [LoopArbiter] to [content]. Wrap the app theme with this once:
 *
 * ```
 * ProvideMotion(inAppReduceMotion = settings.reduceMotion) { RetainTheme { AppNavHost() } }
 * ```
 */
@Composable
fun ProvideMotion(inAppReduceMotion: Boolean = false, forceMotion: Boolean = false, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalMotionEnabled provides rememberMotionEnabled(inAppReduceMotion, forceMotion),
    ) {
        ProvideLoopArbiter(content)
    }
}

/**
 * A tween that snaps when motion is disabled. Use for time-driven colour/alpha changes.
 */
@Composable
fun rememberMotionColor(
    target: Color,
    durationMillis: Int = DURATION_NORMAL,
    label: String = "motionColor",
): State<Color> = animateColorAsState(
    targetValue = target,
    animationSpec = if (LocalMotionEnabled.current) tween(durationMillis) else snap(),
    label = label,
)

// Mirror MotionDurations (fast=200, normal=300, slow=500) from ui/theme/Animations.kt; swap these
// for the real constants if they are accessible without a circular import.
private const val DURATION_FEEDBACK = 150
private const val DURATION_FAST = 200
private const val DURATION_NORMAL = 300
private const val DURATION_SLOW = 500

// endregion

// region ---- One looping animation per screen --------------------------------------------------

/**
 * Hands the single "loop slot" of a screen to one looping animation at a time (rule: a shimmer, a
 * typing indicator and a pulsing timer must never all run together). First claimant wins; others
 * fall back to a static rendering.
 */
@Stable
class LoopArbiter {
    var owner: Any? by mutableStateOf(null)
        private set

    internal fun claim(token: Any) {
        if (owner == null) owner = token
    }

    internal fun release(token: Any) {
        if (owner === token) owner = null
    }
}

/** The screen's [LoopArbiter], or `null` if none was provided (then loops are only gated by motion). */
val LocalLoopArbiter = staticCompositionLocalOf<LoopArbiter?> { null }

/** Provides a fresh [LoopArbiter]; call per screen if screens should not compete with each other. */
@Composable
fun ProvideLoopArbiter(content: @Composable () -> Unit) {
    val arbiter = remember { LoopArbiter() }
    CompositionLocalProvider(LocalLoopArbiter provides arbiter, content = content)
}

/** `true` while the host lifecycle is at least RESUMED. Infinite transitions are gated on this. */
@Composable
fun rememberIsResumed(): Boolean =
    LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)

/**
 * Whether a looping animation may run right now: motion enabled, app resumed, [wantsLoop] true, and
 * this call site owns the screen's loop slot. Loops that return `false` must render statically.
 * The claim is released automatically when the caller leaves composition.
 */
@Composable
fun rememberLoopPermission(wantsLoop: Boolean): Boolean {
    val motion = LocalMotionEnabled.current
    val resumed = rememberIsResumed()
    val arbiter = LocalLoopArbiter.current
    val token = remember { Any() }
    val wants = wantsLoop && motion && resumed
    if (arbiter == null) return wants
    val slotFree = arbiter.owner == null
    DisposableEffect(arbiter, token, wants, slotFree) {
        if (wants) arbiter.claim(token)
        onDispose { arbiter.release(token) }
    }
    return wants && arbiter.owner === token
}

// endregion

// region ---- A. Exam / CBT countdown ------------------------------------------------------------

/** Visual phase of the countdown. Threshold language, not alarm. */
enum class TimerPhase { Normal, Warning, Critical, Expired }

/**
 * Pure countdown math (unit-tested). Reads values; never touches exam timing or pacing.
 */
object TimerMath {
    const val WARNING_SECONDS = 60
    const val CRITICAL_SECONDS = 10
    const val WARNING_FRACTION = 0.25f

    /** Remaining time as a ring fraction in `0f..1f`; `0f` when [total] is not positive. */
    fun fraction(remaining: Int, total: Int): Float =
        if (total <= 0) 0f else remaining.coerceIn(0, total).toFloat() / total

    /**
     * Phase for the ring colour.
     * - [timedOut] -> Expired
     * - last 10 s -> Critical (error token + one subtle 1 Hz pulse)
     * - last 60 s **and** at most 25% of the run left -> Warning (streak/amber token)
     * - otherwise Normal (primary). The 25% guard keeps short runs primary until they truly run low.
     */
    fun phase(remaining: Int, total: Int, timedOut: Boolean): TimerPhase = when {
        timedOut -> TimerPhase.Expired
        remaining <= CRITICAL_SECONDS -> TimerPhase.Critical
        remaining <= WARNING_SECONDS && fraction(remaining, total) <= WARNING_FRACTION -> TimerPhase.Warning
        else -> TimerPhase.Normal
    }

    /** Fixed-width `mm:ss` (minutes grow past 99 rather than wrapping). */
    fun format(remaining: Int): String {
        val s = remaining.coerceAtLeast(0)
        return String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60)
    }
}

/** Spoken, once-per-threshold announcements for [TimerRing]. Pass `stringResource(...)` values. */
@Immutable
data class TimerAnnouncements(
    val running: String = "Time remaining",
    val low: String = "Time is running low",
    val almostUp: String = "Time is almost up",
    val expired: String = "Time is up",
    /** Short minutes unit for the ring's state description, e.g. `"12 min"`. */
    val minutesShort: String = "min",
)

/**
 * Live countdown control: a ring that depletes clockwise with `mm:ss` centred in tabular figures.
 *
 * - **Continuous:** on every integer tick the ring animates toward the *next* second's fraction with
 *   `tween(1000, LinearEasing)`, so a 1 Hz state emission reads as smooth motion. The animation lives
 *   in a local [Animatable] and is drawn in the draw phase, so the session screen never recomposes
 *   per frame.
 * - **Interruptible:** each tick calls `animateTo`; a late or early tick simply retargets.
 * - **Phases:** see [TimerMath.phase]. Critical adds one subtle 1 Hz scale pulse (only if this ring
 *   owns the screen's loop slot, the app is resumed and motion is enabled). No shake, no strobe.
 * - **Expired:** frozen, distinct muted ring, no loop.
 * - **Reduced motion / paused app:** the ring snaps to the current fraction each tick.
 * - **Semantics:** ring and digits are hidden from TalkBack; a polite live region announces only
 *   threshold changes, never every second.
 */
@Composable
fun TimerRing(
    remainingSeconds: Int,
    totalSeconds: Int,
    timedOut: Boolean,
    warningColor: Color,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    strokeWidth: Dp = 4.dp,
    normalColor: Color = MaterialTheme.colorScheme.primary,
    criticalColor: Color = MaterialTheme.colorScheme.error,
    expiredColor: Color = MaterialTheme.colorScheme.outline,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
    announcements: TimerAnnouncements = TimerAnnouncements(),
) {
    val motion = LocalMotionEnabled.current
    val resumed = rememberIsResumed()
    val phase = TimerMath.phase(remainingSeconds, totalSeconds, timedOut)

    val progress = remember { Animatable(TimerMath.fraction(remainingSeconds, totalSeconds)) }
    LaunchedEffect(remainingSeconds, totalSeconds, timedOut, motion, resumed) {
        val now = TimerMath.fraction(remainingSeconds, totalSeconds)
        if (!motion || !resumed || timedOut || remainingSeconds <= 0) {
            progress.snapTo(now)
        } else {
            progress.animateTo(
                TimerMath.fraction(remainingSeconds - 1, totalSeconds),
                tween(1000, easing = LinearEasing),
            )
        }
    }

    val ringColor by rememberMotionColor(
        when (phase) {
            TimerPhase.Normal -> normalColor
            TimerPhase.Warning -> warningColor
            TimerPhase.Critical -> criticalColor
            TimerPhase.Expired -> expiredColor
        },
        label = "timerRingColor",
    )

    val pulseAllowed = rememberLoopPermission(phase == TimerPhase.Critical)
    val pulse = if (pulseAllowed) {
        rememberInfiniteTransition(label = "timerPulse").animateFloat(
            initialValue = 1f,
            targetValue = 1.05f,
            animationSpec = infiniteRepeatable(
                tween(500, easing = FastOutSlowInEasing),
                RepeatMode.Reverse,
            ),
            label = "timerPulseScale",
        )
    } else {
        null
    }

    var announcement by remember { mutableStateOf<String?>(null) }
    val lastPhase = remember { arrayOf(phase) }
    LaunchedEffect(phase) {
        if (phase != lastPhase[0]) {
            lastPhase[0] = phase
            announcement = when (phase) {
                TimerPhase.Warning -> announcements.low
                TimerPhase.Critical -> announcements.almostUp
                TimerPhase.Expired -> announcements.expired
                TimerPhase.Normal -> null
            }
        }
    }

    val minutesLeft = (remainingSeconds.coerceAtLeast(0) + 59) / 60
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val s = pulse?.value ?: 1f
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
            val stroke = strokeWidth.toPx()
            val inset = stroke / 2f
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            val topLeft = Offset(inset, inset)
            if (phase == TimerPhase.Expired) {
                // Distinct frozen state: muted full ring, no progress arc.
                drawArc(
                    color = expiredColor.copy(alpha = 0.5f),
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(stroke),
                )
            } else {
                drawArc(
                    color = trackColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(stroke),
                )
                val f = progress.value
                // Arc end stays at 12 o'clock; its start retreats clockwise as time runs out.
                drawArc(
                    color = ringColor,
                    startAngle = -90f + 360f * (1f - f),
                    sweepAngle = 360f * f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            text = TimerMath.format(remainingSeconds),
            style = textStyle.copy(fontFeatureSettings = "tnum"),
            color = if (phase == TimerPhase.Expired) expiredColor else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.clearAndSetSemantics {
                contentDescription = announcements.running
                stateDescription = if (phase == TimerPhase.Expired) announcements.expired
                else "$minutesLeft ${announcements.minutesShort}"
            },
        )
        announcement?.let { message ->
            Box(
                Modifier
                    .size(1.dp)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = message
                    },
            )
        }
    }
}

// endregion

// region ---- B. Run progress --------------------------------------------------------------------

/**
 * Segmented "question n of N" bar.
 *
 * Segments fill forward with a gentle spring and empty backwards with a slightly faster, non-bouncy
 * spring. The first composition is never animated (the run starts honestly full/empty). Above
 * [maxSegments] it degrades to one continuous segment so a long run stays legible.
 * Reduced motion: snaps. Fill is drawn in the draw phase and mirrors under RTL.
 *
 * @param filled number of questions reached (1-based current question), `0..total`.
 */
@Composable
fun SegmentedRunProgress(
    filled: Int,
    total: Int,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    gap: Dp = 4.dp,
    maxSegments: Int = 24,
    fillColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    description: String = "Question $filled of $total",
) {
    if (total <= 0) return
    val motion = LocalMotionEnabled.current
    val safeFilled = filled.coerceIn(0, total)
    val previous = remember { intArrayOf(safeFilled) }
    val goingBack = safeFilled < previous[0]
    SideEffect { previous[0] = safeFilled }

    val spec = when {
        !motion -> snap<Float>()
        goingBack -> spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
        else -> spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)
    }

    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        if (total > maxSegments) {
            val f by animateFloatAsState(safeFilled.toFloat() / total, spec, label = "runProgress")
            ProgressSegment(Modifier.weight(1f), height, trackColor, fillColor) { f }
        } else {
            repeat(total) { index ->
                val f by animateFloatAsState(if (index < safeFilled) 1f else 0f, spec, label = "segment$index")
                ProgressSegment(Modifier.weight(1f), height, trackColor, fillColor) { f }
            }
        }
    }
}

@Composable
private fun ProgressSegment(
    modifier: Modifier,
    height: Dp,
    trackColor: Color,
    fillColor: Color,
    fraction: () -> Float,
) {
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(50))
            .background(trackColor)
            .drawBehind {
                val w = size.width * fraction().coerceIn(0f, 1f)
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f
                drawRect(fillColor, Offset(x, 0f), Size(w, size.height))
            },
    )
}

// endregion

// region ---- C. Answer feedback and question transition -----------------------------------------

/** Feedback state of an answer option card. */
enum class OptionFeedback { Idle, Selected, Correct, Wrong }

/** Animated container + border colours for an option card. */
@Immutable
class OptionColors(val container: Color, val border: Color)

/**
 * Animates the option card container and border colour (150 ms tween; snaps under reduced motion).
 * Pair with the existing `successCheck` for [OptionFeedback.Correct] and `Modifier.shakeOnError(trigger)`
 * for [OptionFeedback.Wrong]; this function only owns colour.
 *
 * @param correct semantic "success" colour (pass SemanticTheme.colors' success token).
 */
@Composable
fun animateOptionColors(
    feedback: OptionFeedback,
    correct: Color,
    wrong: Color = MaterialTheme.colorScheme.error,
    selected: Color = MaterialTheme.colorScheme.primary,
    surface: Color = MaterialTheme.colorScheme.surface,
    idleBorder: Color = MaterialTheme.colorScheme.outlineVariant,
): OptionColors {
    fun tint(c: Color) = c.copy(alpha = 0.12f).compositeOver(surface)
    val container by rememberMotionColor(
        when (feedback) {
            OptionFeedback.Idle -> surface
            OptionFeedback.Selected -> tint(selected)
            OptionFeedback.Correct -> tint(correct)
            OptionFeedback.Wrong -> tint(wrong)
        },
        DURATION_FEEDBACK,
        "optionContainer",
    )
    val border by rememberMotionColor(
        when (feedback) {
            OptionFeedback.Idle -> idleBorder
            OptionFeedback.Selected -> selected
            OptionFeedback.Correct -> correct
            OptionFeedback.Wrong -> wrong
        },
        DURATION_FEEDBACK,
        "optionBorder",
    )
    return OptionColors(container, border)
}

/**
 * 0.98 press scale driven by a finger, so it uses a spring. Read in the layer, so no recomposition.
 * If your cards already use `pressable`/`bounceClick` (which scale), skip this and use only colours.
 */
fun Modifier.optionPressScale(interactionSource: InteractionSource): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.98f else 1f,
        spring(stiffness = Spring.StiffnessMedium),
        label = "optionPress",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Question change: cross-fade plus a small horizontal slide that follows next vs previous
 * (RTL-aware), 220 ms. The incoming stem is composed whole; it never reveals word by word.
 * Reduced motion: instant swap. The first question is not animated.
 */
@Composable
fun QuestionTransition(
    questionIndex: Int,
    modifier: Modifier = Modifier,
    content: @Composable (Int) -> Unit,
) {
    val motion = LocalMotionEnabled.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    AnimatedContent(
        targetState = questionIndex,
        modifier = modifier,
        transitionSpec = {
            if (!motion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val forward = targetState > initialState
                val dir = (if (forward) 1 else -1) * (if (rtl) -1 else 1)
                (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { dir * it / 8 }) togetherWith
                    (fadeOut(tween(150)) + slideOutHorizontally(tween(220)) { -dir * it / 8 }) using
                    SizeTransform(clip = false) { _, _ -> snap() }
            }
        },
        label = "questionTransition",
    ) { index -> content(index) }
}

// endregion

// region ---- D. Results reveal ------------------------------------------------------------------

/**
 * Accuracy ring that sweeps from 0 to [fraction] once when first shown (500-ish ms ease-out), and
 * retargets if [fraction] changes. Reduced motion: drawn at the final value. Score text goes in
 * [center] (use `rememberCountUpValue` there; skip it when [LocalMotionEnabled] is false).
 */
@Composable
fun AccuracyRing(
    fraction: Float,
    modifier: Modifier = Modifier,
    size: Dp = 120.dp,
    strokeWidth: Dp = 10.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    center: @Composable BoxScope.() -> Unit = {},
) {
    val motion = LocalMotionEnabled.current
    val target = fraction.coerceIn(0f, 1f)
    val sweep = remember { Animatable(if (motion) 0f else target) }
    LaunchedEffect(target, motion) {
        if (motion) sweep.animateTo(target, tween(DURATION_SLOW + 300, easing = FastOutSlowInEasing))
        else sweep.snapTo(target)
    }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
            val stroke = strokeWidth.toPx()
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            val topLeft = Offset(stroke / 2f, stroke / 2f)
            drawArc(trackColor, -90f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            drawArc(
                color, -90f, 360f * sweep.value, false, topLeft, arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        center()
    }
}

/** Pure rule for when a results screen earns a celebration (unit-tested). */
object ResultBeats {
    /** Never on a failed or timed-out run; only on a genuine beat. */
    fun shouldCelebrate(
        timedOut: Boolean,
        failed: Boolean,
        newBest: Boolean,
        streakMilestone: Boolean,
        firstPerfect: Boolean,
    ): Boolean = !timedOut && !failed && (newBest || streakMilestone || firstPerfect)
}

/**
 * Shows [content] (e.g. `confettiBurst(seed)`) once per [seed] for at most [durationMillis]
 * (<= 2 s), then removes it. Survives rotation without replaying. Draws nothing under reduced motion
 * or when not [eligible]. Keep [content] non-interactive so it never blocks taps.
 */
@Composable
fun CelebrationOnce(
    seed: Long,
    eligible: Boolean,
    modifier: Modifier = Modifier,
    durationMillis: Long = 1800,
    content: @Composable BoxScope.() -> Unit,
) {
    val motion = LocalMotionEnabled.current
    var consumed by rememberSaveable(seed) { mutableStateOf(false) }
    if (eligible && motion && !consumed) {
        LaunchedEffect(seed) {
            delay(durationMillis)
            consumed = true
        }
        Box(modifier.fillMaxSize(), content = content)
    }
}

// endregion

// region ---- E. Dashboard live state ------------------------------------------------------------

/**
 * Returns a counter that increments only when [value] **increases** after first composition.
 * Feed it to `pulseOnce(trigger)` for the streak flame: nothing plays on first composition or when
 * the value is unchanged or lower.
 */
@Composable
fun rememberIncreaseTrigger(value: Int): Int {
    var trigger by remember { mutableIntStateOf(0) }
    val last = remember { intArrayOf(value) }
    LaunchedEffect(value) {
        if (value > last[0]) trigger++
        last[0] = value
    }
    return trigger
}

/**
 * `true` for [holdMillis] after [value] changes **during this session** (never on first
 * composition). Drives the short "just used" beat on the quota bar.
 */
@Composable
fun rememberJustChanged(value: Int, holdMillis: Long = 600): Boolean {
    var active by remember { mutableStateOf(false) }
    val last = remember { intArrayOf(value) }
    LaunchedEffect(value) {
        if (value != last[0]) {
            last[0] = value
            active = true
            delay(holdMillis)
            active = false
        }
    }
    return active
}

/**
 * Settling, shimmer-free "just used" beat: a 1.0 -> 1.06 vertical scale on the bar's layer
 * (graphicsLayer only, no layout change). No-op under reduced motion or when [active] is false.
 */
fun Modifier.justUsedBeat(active: Boolean): Modifier = composed {
    val motion = LocalMotionEnabled.current
    val scale by animateFloatAsState(
        if (active && motion) 1.06f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "justUsed",
    )
    graphicsLayer { scaleY = scale }
}

/**
 * Day number for `ExamCountdownCard`: slides and fades on change (200 ms), no layout animation
 * (size changes snap), not animated on first composition. Reduced motion: plain swap.
 */
@Composable
fun AnimatedDayNumber(
    days: Int,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val motion = LocalMotionEnabled.current
    AnimatedContent(
        targetState = days,
        modifier = modifier,
        transitionSpec = {
            if (!motion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val down = targetState < initialState
                val dir = if (down) 1 else -1
                (fadeIn(tween(DURATION_FAST)) + slideInVertically(tween(DURATION_FAST)) { -dir * it / 2 }) togetherWith
                    (fadeOut(tween(DURATION_FEEDBACK)) + slideOutVertically(tween(DURATION_FAST)) { dir * it / 2 }) using
                    SizeTransform(clip = false) { _, _ -> snap() }
            }
        },
        label = "dayNumber",
    ) { d -> Text(d.toString(), style = style.copy(fontFeatureSettings = "tnum"), color = color) }
}

// For the final-week container, use: val container by rememberMotionColor(if (days <= 7) finalWeek else normal)

// endregion

// region ---- F. Tutor / AI generation -----------------------------------------------------------

/**
 * Subtle indeterminate treatment for a message bubble while a reply is in flight: a thin line along
 * the bottom edge with a soft highlight sweeping across (1.4 s linear loop, mirrors under RTL).
 * Never a percentage. Only sweeps while it owns the screen's loop slot; otherwise (or under reduced
 * motion) it draws a still, faint line. Clip the bubble to its shape so the line follows the corners.
 */
fun Modifier.generationProgress(
    active: Boolean,
    color: Color,
    thickness: Dp = 2.dp,
): Modifier = composed {
    if (!active) return@composed this
    val allowed = rememberLoopPermission(true)
    val sweep = if (allowed) {
        rememberInfiniteTransition(label = "generation").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "sweep",
        )
    } else {
        null
    }
    drawWithContent {
        drawContent()
        val h = thickness.toPx()
        val y = size.height - h
        drawRect(color.copy(alpha = 0.18f), Offset(0f, y), Size(size.width, h))
        if (sweep != null) {
            val w = size.width * 0.3f
            var x = (size.width + w) * sweep.value - w
            if (layoutDirection == LayoutDirection.Rtl) x = size.width - x - w
            clipRect(0f, y, size.width, size.height) {
                drawRect(color, Offset(x, y), Size(w, h))
            }
        }
    }
}

/**
 * Thin caret drawn at the end of streamed text. Blinks (1.06 s period) only while [streaming] and
 * while it owns the loop slot; solid otherwise while streaming; gone the moment streaming stops, so
 * it "stops on the last word". Drawn in the draw phase, so it never reflows text.
 *
 * Usage: capture `onTextLayout = { layout = it }` on the `Text` and pass `{ layout }` here.
 */
fun Modifier.streamingCaret(
    layout: () -> TextLayoutResult?,
    streaming: Boolean,
    color: Color,
    width: Dp = 2.dp,
): Modifier = composed {
    val allowed = rememberLoopPermission(streaming)
    val blink = if (allowed) {
        rememberInfiniteTransition(label = "caret").animateFloat(
            1f, 0f, infiniteRepeatable(tween(530, easing = LinearEasing), RepeatMode.Reverse), label = "caretAlpha",
        )
    } else {
        null
    }
    drawWithContent {
        drawContent()
        val result = layout()
        if (streaming && result != null) {
            val rect = result.getCursorRect(result.layoutInput.text.length)
            drawRect(
                color.copy(alpha = blink?.value ?: 1f),
                Offset(rect.left, rect.top),
                Size(width.toPx(), rect.height),
            )
        }
    }
}

/** `true` when the last item is fully in view (within [tolerancePx]). */
fun LazyListState.isAtBottom(tolerancePx: Int = 8): Boolean {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return true
    return last.index == info.totalItemsCount - 1 &&
        last.offset + last.size <= info.viewportEndOffset + tolerancePx
}

/**
 * Keeps the list pinned to the end while [streamKey] changes (e.g. revealed text length), but only if
 * the user was already at the bottom when they last stopped scrolling. Scrolling away unpins;
 * returning to the bottom re-pins. Uses instant scrolls so it never fights the finger.
 * Assumes a non-reversed list whose last item is the streaming bubble.
 */
@Composable
fun FollowStreamAtBottom(listState: LazyListState, streamKey: Any?) {
    var pinned by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .filter { !it }
            .collect { pinned = listState.isAtBottom() }
    }
    val pinnedNow by rememberUpdatedState(pinned)
    LaunchedEffect(streamKey) {
        if (pinnedNow) {
            val last = listState.layoutInfo.totalItemsCount - 1
            if (last >= 0) {
                listState.scrollToItem(last)
                listState.scrollBy(10_000f) // clamps at the end; handles a bubble taller than the viewport
            }
        }
    }
}

// endregion

// region ---- G. List life -----------------------------------------------------------------------

/**
 * Tracks which list keys are new since the previous load. The first non-empty load is the baseline
 * (nothing animates), later arrivals are "new". Keys are consumed shortly after they animate so
 * scroll-recycled items never replay `floatIn`.
 */
@Stable
class NewItemTracker<K> internal constructor() {
    private var baselined = false
    private val seen = HashSet<K>()
    private val fresh = HashSet<K>()

    internal fun update(keys: List<K>) {
        val current = keys.toSet()
        if (!baselined) {
            if (current.isNotEmpty()) {
                baselined = true
                seen += current
            }
        } else {
            fresh += (current - seen)
            seen += current
        }
    }

    internal fun isNew(key: K) = key in fresh
    internal fun consume(key: K) { fresh.remove(key) }
}

/** Remembers a [NewItemTracker] updated from [keys] (call at the top of the list screen). */
@Composable
fun <K> rememberNewItemTracker(keys: List<K>): NewItemTracker<K> {
    val tracker = remember { NewItemTracker<K>() }
    tracker.update(keys) // plain, idempotent bookkeeping; not snapshot state
    return tracker
}

/**
 * Inside a lazy item: `true` only the first time this key appears after the baseline load. Apply with
 * `if (animate) Modifier.floatIn(index) else Modifier`. Consumed after 600 ms.
 */
@Composable
fun <K> NewItemTracker<K>.rememberAnimateAsNew(key: K): Boolean {
    val motion = LocalMotionEnabled.current
    val animate = remember(key) { motion && isNew(key) }
    LaunchedEffect(key) {
        if (animate) {
            delay(600)
            consume(key)
        }
    }
    return animate
}

// Pull-to-refresh: no new code. Use the existing pullToRefreshBrand, and only toggle its refreshing
// flag from real load state.

// endregion
