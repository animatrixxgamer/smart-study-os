package com.smartstudy.app.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideIntoContainer
import androidx.compose.animation.slideOutOfContainer
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder

/**
 * Direction of a screen-to-screen navigation, used to pick which way the
 * slide animation should run.
 */
enum class SlideDirection {
    Forward, // new screen slides in from the right
    Backward, // new screen slides in from the left
}

private const val SLIDE_DURATION_MS = 300
private const val TAB_FADE_DURATION_MS = 150

private val slideEasing = tween<Float>(
    durationMillis = SLIDE_DURATION_MS,
    easing = FastOutSlowInEasing,
)

private val slideOffsetEasing = tween<androidx.compose.ui.unit.IntOffset>(
    durationMillis = SLIDE_DURATION_MS,
    easing = FastOutSlowInEasing,
)

/**
 * Holds the intent of the *next* navigation event so the NavHost's transition
 * lambdas (which are evaluated for every entry change, including system back
 * and bottom-nav swaps) know how to animate it.
 *
 * Process-local, transient state — it only needs to be correct for the
 * duration of a single transition.
 */
object NavigationTransitionState {

    enum class Kind { SLIDE, TAB_SWITCH }

    var kind: Kind = Kind.SLIDE
        private set

    var direction: SlideDirection = SlideDirection.Forward
        private set

    internal fun markSlide(direction: SlideDirection) {
        this.kind = Kind.SLIDE
        this.direction = direction
    }

    internal fun markTabSwitch() {
        this.kind = Kind.TAB_SWITCH
    }
}

/**
 * Navigate to [route] with a slide transition.
 *
 * - [SlideDirection.Forward] (default): new screen slides in from the right
 *   and fades in, old screen slides left and fades out.
 * - [SlideDirection.Backward]: the reverse — for programmatic "back-like"
 *   navigation that wants the backward animation without popping the stack.
 */
fun NavHostController.navigateWithSlide(
    route: String,
    direction: SlideDirection = SlideDirection.Forward,
    builder: NavOptionsBuilder.() -> Unit = {},
) {
    NavigationTransitionState.markSlide(direction)
    navigate(route, builder)
}

/**
 * Navigate to [route] as a bottom-navigation tab switch: fade only, no slide.
 * Use from NavigationBar item handlers instead of [navigateWithSlide].
 */
fun NavHostController.navigateAsTabSwitch(
    route: String,
    builder: NavOptionsBuilder.() -> Unit = {},
) {
    NavigationTransitionState.markTabSwitch()
    navigate(route, builder)
}

// ---------------------------------------------------------------------
// Transition lambdas — plug into every composable() in the NavHost.
// ---------------------------------------------------------------------

val slideEnterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    when (NavigationTransitionState.kind) {
        NavigationTransitionState.Kind.TAB_SWITCH ->
            fadeIn(animationSpec = tween(TAB_FADE_DURATION_MS))

        NavigationTransitionState.Kind.SLIDE -> {
            val edge = when (NavigationTransitionState.direction) {
                SlideDirection.Forward -> AnimatedContentTransitionScope.SlideDirection.Left
                SlideDirection.Backward -> AnimatedContentTransitionScope.SlideDirection.Right
            }
            slideIntoContainer(
                towards = edge,
                animationSpec = slideOffsetEasing,
            ) + fadeIn(animationSpec = slideEasing)
        }
    }
}

val slideExitTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    when (NavigationTransitionState.kind) {
        NavigationTransitionState.Kind.TAB_SWITCH ->
            fadeOut(animationSpec = tween(TAB_FADE_DURATION_MS))

        NavigationTransitionState.Kind.SLIDE -> {
            val edge = when (NavigationTransitionState.direction) {
                SlideDirection.Forward -> AnimatedContentTransitionScope.SlideDirection.Left
                SlideDirection.Backward -> AnimatedContentTransitionScope.SlideDirection.Right
            }
            slideOutOfContainer(
                towards = edge,
                animationSpec = slideOffsetEasing,
            ) + fadeOut(animationSpec = slideEasing)
        }
    }
}

/**
 * Pop transitions (system back) always animate as the reverse of a forward
 * slide, independent of [NavigationTransitionState], since back navigation
 * doesn't go through [navigateWithSlide].
 */
val slidePopEnterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    slideIntoContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Right,
        animationSpec = slideOffsetEasing,
    ) + fadeIn(animationSpec = slideEasing)
}

val slidePopExitTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    slideOutOfContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Left,
        animationSpec = slideOffsetEasing,
    ) + fadeOut(animationSpec = slideEasing)
}
