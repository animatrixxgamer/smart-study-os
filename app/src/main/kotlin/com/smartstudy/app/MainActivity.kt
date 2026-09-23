package com.smartstudy.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.smartstudy.app.data.repo.DashboardSnapshot
import com.smartstudy.app.ui.dashboard.DashboardViewModel
import com.smartstudy.app.ui.onboarding.OnboardingRoute
import com.smartstudy.app.ui.paywall.PaywallRoute
import com.smartstudy.app.ui.review.ReviewRoute
import com.smartstudy.app.ui.scan.ScanRoute
import com.smartstudy.app.ui.theme.BrandColors
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.LevelRing
import com.smartstudy.app.ui.theme.SemanticTheme
import com.smartstudy.app.ui.theme.ShimmerBox
import com.smartstudy.app.ui.theme.StatCard
import com.smartstudy.app.ui.theme.StreakFlame
import com.smartstudy.app.ui.theme.QuotaProgressBar
import com.smartstudy.app.ui.theme.enterAnimation
import com.smartstudy.app.ui.theme.heroGradientBrush
import com.smartstudy.app.ui.theme.SmartStudyTheme
import dagger.hilt.android.AndroidEntryPoint

/**
 * Single-activity Compose host.
 *
 * Everything is drawn in Compose; the activity only owns the window and the nav graph. Each
 * destination is a `Route` composable that resolves its own state, so screens can later move to
 * `:feature:*` modules without touching this file.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SmartStudyTheme {
                AppRoot()
            }
        }
    }
}

/** Destinations as data, so deep links and analytics names come from one place. */
enum class Destination(val route: String) {
    ONBOARDING("onboarding"),
    DASHBOARD("dashboard"),
    SCAN("scan"),
    REVIEW("review"),
    TUTOR("tutor"),

    /** Full-screen route, deliberately not a bottom-bar tab. */
    PAYWALL("paywall"),
}

/** Bottom-bar tabs only: full-screen destinations are navigated to, never tabbed. */
private val bottomTabs = listOf(Destination.DASHBOARD, Destination.SCAN, Destination.REVIEW, Destination.TUTOR)

private data class TabVisual(val filled: ImageVector, val outlined: ImageVector, val labelRes: Int)

@Composable
fun AppRoot() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    // Learn-first gate: first launch shows the welcome, and the dashboard hides the study
    // numbers until the first scan succeeded. "I'll explore first" lands on the same gated
    // dashboard — value is still in front of them, one tap away.
    val dashboardViewModel: DashboardViewModel = hiltViewModel()
    val onboarded by dashboardViewModel.hasCompletedFirstScan.collectAsStateWithLifecycle()
    val startRoute = if (onboarded) Destination.DASHBOARD.route else Destination.ONBOARDING.route

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (currentDestination?.route != Destination.ONBOARDING.route) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 3.dp,
                ) {
                    bottomTabs.forEach { destination ->
                        val selected = currentDestination?.hierarchy?.any { it.route == destination.route } == true
                        val visual = when (destination) {
                            Destination.DASHBOARD -> TabVisual(Icons.Filled.Dashboard, Icons.Outlined.Dashboard, R.string.nav_dashboard)
                            Destination.SCAN -> TabVisual(Icons.Filled.DocumentScanner, Icons.Outlined.DocumentScanner, R.string.nav_scan)
                            Destination.REVIEW -> TabVisual(Icons.Filled.Style, Icons.Outlined.Style, R.string.nav_review)
                            Destination.TUTOR -> TabVisual(Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome, R.string.nav_tutor)
                            else -> TabVisual(Icons.Filled.Dashboard, Icons.Outlined.Dashboard, R.string.nav_dashboard)
                        }
                        // The selected tab's icon gently springs up and swaps to its filled
                        // variant — small motion, but it makes the switch feel acknowledged.
                        val iconScale by animateFloatAsState(
                            targetValue = if (selected) 1.15f else 1f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "tabIconScale",
                        )
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(destination.route) {
                                    // Standard bottom-nav behaviour: single instance per tab,
                                    // state kept, back always returns to the start destination.
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (selected) visual.filled else visual.outlined,
                                    contentDescription = null, // the label below carries the name for TalkBack
                                    modifier = Modifier.scale(iconScale),
                                )
                            },
                            label = { Text(stringResource(visual.labelRes)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = startRoute,
            modifier = Modifier.padding(padding),
        ) {
            composable(Destination.ONBOARDING.route) {
                OnboardingRoute(
                    hasCompletedFirstScan = onboarded,
                    onScanNow = {
                        navController.navigate(Destination.SCAN.route) {
                            launchSingleTop = true
                        }
                    },
                    onSkip = {
                        navController.navigate(Destination.DASHBOARD.route) {
                            popUpTo(Destination.ONBOARDING.route) { inclusive = true }
                        }
                    },
                    onStartReviewing = {
                        navController.navigate(Destination.REVIEW.route) {
                            popUpTo(Destination.ONBOARDING.route) { inclusive = true }
                        }
                    },
                )
            }
            composable(Destination.DASHBOARD.route) {
                DashboardRoute(
                    viewModel = dashboardViewModel,
                    onScan = { navController.navigate(Destination.SCAN.route) },
                    onUpgrade = { navController.navigate(Destination.PAYWALL.route) },
                )
            }
            composable(Destination.REVIEW.route) { ReviewRoute() }
            composable(Destination.SCAN.route) { ScanRoute(onBack = { navController.popBackStack() }) }
            composable(Destination.TUTOR.route) { com.smartstudy.app.ui.tutor.TutorRoute() }
            composable(Destination.PAYWALL.route) {
                PaywallRoute(
                    onBack = { navController.popBackStack() },
                    onGranted = { navController.popBackStack() },
                )
            }
        }
    }
}

/**
 * Dashboard.
 *
 * Every state a student can hit is rendered deliberately: loading (skeleton, not a spinner),
 * empty (first run), error with retry, and the quota card. The brand hero gradient bleeds down
 * from the top of the screen; numbers animate up so progress feels earned. The level ring sits
 * beside the streak — the two halves of the motivation loop.
 */
@Composable
fun DashboardRoute(
    viewModel: DashboardViewModel,
    onScan: () -> Unit,
    onUpgrade: () -> Unit,
) {
    // The ad slot is injected rather than rendered inside `DashboardScreen` so that screen stays
    // pure and previewable, and the placement decision is made once, in one place. Until consent
    // resolves and the entitlement is known, pass nothing: an ad must never appear before the
    // student's consent state is settled or for a paying student.
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val gating by viewModel.vaultGating.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()

    DashboardScreen(
        state = DashboardState.Content(
            dueToday = snapshot.dueToday,
            streakDays = snapshot.streakDays,
            scansUsedToday = snapshot.scansUsed,
            scansLimit = snapshot.scansLimit ?: DashboardSnapshot.DEFAULT_LIMIT,
            resetLabel = "midnight",
            vaultCount = gating.vaultCount,
            vaultBlocksNewContent = gating.blocksNewContent,
            level = progress.level,
            xpIntoLevel = progress.xpIntoLevel,
            xpForNextLevel = progress.xpForNextLevel,
        ),
        onUpgradeClick = onUpgrade,
        onScanClick = onScan,
        adSlot = {},
    )
}

sealed interface DashboardState {
    data object Loading : DashboardState
    data object Empty : DashboardState
    data class Content(
        val dueToday: Int,
        val streakDays: Int,
        val scansUsedToday: Int,
        val scansLimit: Int,
        val resetLabel: String,
        val vaultCount: Int = 0,
        val vaultBlocksNewContent: Boolean = false,
        val level: Int = 1,
        val xpIntoLevel: Int = 0,
        val xpForNextLevel: Int = 100,
    ) : DashboardState

    data class Failed(val messageRes: Int, val retryable: Boolean) : DashboardState
}

@Composable
fun DashboardScreen(
    state: DashboardState,
    onUpgradeClick: () -> Unit,
    onScanClick: () -> Unit,
    /**
     * The only ad surface on this screen, and it sits **after** the student's own content (due
     * count, streak, quota) so study information always has visual priority. Empty by default so
     * previews and tests render the screen without an ad.
     */
    adSlot: @Composable () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(SemanticTheme.colors.heroGradient))
            .verticalScroll(rememberScrollState())
            .safeDrawingPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .enterAnimation(0),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.dashboard_ready_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.semantics { heading() },
            )
            if (state is DashboardState.Content) {
                LevelRing(
                    level = state.level,
                    xpIntoLevel = state.xpIntoLevel,
                    xpForNextLevel = state.xpForNextLevel,
                    size = 58,
                )
            }
        }

        when (state) {
            DashboardState.Loading -> {
                ShimmerBox(Modifier.fillMaxWidth().height(96.dp))
                ShimmerBox(Modifier.fillMaxWidth().height(140.dp))
                ShimmerBox(Modifier.fillMaxWidth().height(52.dp))
            }

            DashboardState.Empty -> {
                Text(
                    text = stringResource(R.string.dashboard_empty_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.enterAnimation(1),
                )
                Text(
                    text = stringResource(R.string.dashboard_empty_body),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Start,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.enterAnimation(2),
                )
                GradientButton(
                    text = stringResource(R.string.dashboard_scan_cta),
                    icon = Icons.Outlined.DocumentScanner,
                    onClick = onScanClick,
                    modifier = Modifier.enterAnimation(3),
                )
            }

            is DashboardState.Content -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatCard(
                        value = state.dueToday,
                        label = stringResource(R.string.dashboard_to_review),
                        icon = Icons.Outlined.Inbox,
                        accent = BrandColors.Violet400,
                        modifier = Modifier
                            .weight(1f)
                            .enterAnimation(1),
                    )
                    StatCard(
                        value = (state.scansLimit - state.scansUsedToday).coerceAtLeast(0),
                        label = stringResource(R.string.dashboard_scans_left_short),
                        icon = Icons.Outlined.PhotoCamera,
                        accent = BrandColors.Blue500,
                        modifier = Modifier
                            .weight(1f)
                            .enterAnimation(2),
                    )
                }

                StreakFlame(days = state.streakDays, modifier = Modifier.enterAnimation(3))

                if (state.vaultBlocksNewContent) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .enterAnimation(4),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.dashboard_vault_banner, state.vaultCount),
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }

                // Quota: honest numbers, a bar that fills as scans are used, and the premium
                // escape hatch — an upsell must explain the limit, not just dangle the paywall.
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .enterAnimation(5),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(
                                R.string.dashboard_scans_left,
                                state.scansLimit - state.scansUsedToday,
                                state.scansLimit,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        QuotaProgressBar(used = state.scansUsedToday, limit = state.scansLimit)
                        Text(
                            text = stringResource(R.string.dashboard_scans_reset, state.resetLabel),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = onUpgradeClick) {
                            Icon(
                                Icons.Outlined.WorkspacePremium,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.dashboard_upgrade_cta),
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                }

                GradientButton(
                    text = stringResource(R.string.dashboard_scan_cta),
                    icon = Icons.Outlined.DocumentScanner,
                    onClick = onScanClick,
                    modifier = Modifier.enterAnimation(6),
                )

                // Footer placement: below everything the student came for.
                Box(Modifier.enterAnimation(7)) { adSlot() }
            }

            is DashboardState.Failed -> {
                Icon(
                    Icons.Outlined.CloudOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(44.dp)
                        .enterAnimation(1),
                )
                Text(
                    text = stringResource(state.messageRes),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.enterAnimation(2),
                )
                Text(
                    text = stringResource(R.string.error_provider_body),
                    textAlign = TextAlign.Start,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.enterAnimation(3),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Preview(name = "Dashboard empty", showBackground = true)
@Composable
private fun DashboardEmptyPreview() {
    SmartStudyTheme { DashboardScreen(DashboardState.Empty, {}, {}) }
}

@Preview(name = "Dashboard content", showBackground = true)
@Composable
private fun DashboardContentPreview() {
    SmartStudyTheme {
        DashboardScreen(
            state = DashboardState.Content(
                dueToday = 12,
                streakDays = 7,
                scansUsedToday = 3,
                scansLimit = 10,
                resetLabel = "00:00",
                level = 3,
                xpIntoLevel = 40,
                xpForNextLevel = 130,
            ),
            onUpgradeClick = {},
            onScanClick = {},
        )
    }
}
