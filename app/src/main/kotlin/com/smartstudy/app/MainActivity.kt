package com.smartstudy.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartstudy.app.data.repo.DashboardSnapshot
import com.smartstudy.app.ui.dashboard.DashboardViewModel
import com.smartstudy.app.ui.paywall.PaywallRoute
import com.smartstudy.app.ui.review.ReviewRoute
import com.smartstudy.app.ui.scan.ScanRoute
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

/**
 * Theme.
 *
 *  - Material 3 with an explicit brand scheme for the neutral palette.
 *  - **Dynamic colour is enabled only if the product allows it.** Here it is OFF by default
 *    (see [useDynamicColor]): quiz feedback colours (correct/incorrect) must stay unambiguous,
 *    and a wallpaper-derived palette can render "incorrect" red as something close to "correct"
 *    green. Turn it on only with a contrast-validated mapping.
 *  - Semantic colours from the scheme are used everywhere; no raw hex in screens.
 */
@Composable
fun SmartStudyTheme(
    darkTheme: Boolean = androidx.compose.foundation.isSystemInDarkTheme(),
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        useDynamicColor && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

        darkTheme -> darkColorScheme(
            primary = Color(0xFF9FC2FF),
            secondary = Color(0xFFB9C8E4),
            surface = Color(0xFF111318),
        )

        else -> lightColorScheme(
            primary = Color(0xFF2E5AAC),
            secondary = Color(0xFF5A6B8C),
            surface = Color(0xFFFFFBFF),
        )
    }

    MaterialTheme(colorScheme = colorScheme, content = content)
}

/** Destinations as data, so deep links and analytics names come from one place. */
enum class Destination(val route: String) {
    DASHBOARD("dashboard"),
    SCAN("scan"),
    REVIEW("review"),

    /** Full-screen route, deliberately not a bottom-bar tab. */
    PAYWALL("paywall"),
}

/** Bottom-bar tabs only: full-screen destinations are navigated to, never tabbed. */
private val bottomTabs = listOf(Destination.DASHBOARD, Destination.SCAN, Destination.REVIEW)

@Composable
fun AppRoot() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    Scaffold(
        bottomBar = {
            NavigationBar {
                bottomTabs.forEach { destination ->
                    val selected = currentDestination?.hierarchy?.any { it.route == destination.route } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            navController.navigate(destination.route) {
                                // Standard bottom-nav behaviour: single instance per tab, state kept,
                                // back always returns to the start destination.
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            val (icon, labelRes) = when (destination) {
                                Destination.DASHBOARD -> Icons.Outlined.Dashboard to R.string.nav_dashboard
                                Destination.SCAN -> Icons.Outlined.DocumentScanner to R.string.nav_scan
                                Destination.REVIEW -> Icons.Outlined.Style to R.string.nav_review
                                Destination.PAYWALL -> Icons.Outlined.WorkspacePremium to R.string.paywall_title
                            }
                            // Icon-only controls must carry a content description for TalkBack.
                            Icon(icon, contentDescription = stringResource(labelRes))
                        },
                        label = {
                            Text(
                                when (destination) {
                                    Destination.DASHBOARD -> stringResource(R.string.nav_dashboard)
                                    Destination.SCAN -> stringResource(R.string.nav_scan)
                                    Destination.REVIEW -> stringResource(R.string.nav_review)
                                    Destination.PAYWALL -> stringResource(R.string.paywall_title)
                                },
                            )
                        },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Destination.DASHBOARD.route,
            modifier = Modifier.padding(padding),
        ) {
            composable(Destination.DASHBOARD.route) {
                DashboardRoute(
                    onScan = { navController.navigate(Destination.SCAN.route) },
                    onUpgrade = { navController.navigate(Destination.PAYWALL.route) },
                )
            }
            composable(Destination.REVIEW.route) { ReviewRoute() }
            composable(Destination.SCAN.route) { ScanRoute(onBack = { navController.popBackStack() }) }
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
 * Every state a student can hit is rendered deliberately: loading, empty (first run), error with
 * retry, and the quota banner. Skeleton-vs-spinner and empty-vs-error choices are product
 * decisions, so they are explicit here rather than accidental.
 */
@Composable
fun DashboardRoute(
    viewModel: DashboardViewModel = hiltViewModel(),
    onScan: () -> Unit,
    onUpgrade: () -> Unit,
) {
    // The ad slot is injected rather than rendered inside `DashboardScreen` so that screen stays
    // pure and previewable, and the placement decision is made once, in one place. Until consent
    // resolves and the entitlement is known, pass nothing: an ad must never appear before the
    // student's consent state is settled or for a paying student.
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val gating by viewModel.vaultGating.collectAsStateWithLifecycle()

    DashboardScreen(
        state = DashboardState.Content(
            dueToday = snapshot.dueToday,
            streakDays = snapshot.streakDays,
            scansUsedToday = snapshot.scansUsed,
            scansLimit = snapshot.scansLimit ?: DashboardSnapshot.DEFAULT_LIMIT,
            resetLabel = "midnight",
            vaultCount = gating.vaultCount,
            vaultBlocksNewContent = gating.blocksNewContent,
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
            .safeDrawingPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (state) {
            DashboardState.Loading -> {
                CircularProgressIndicator()
                Text(stringResource(R.string.review_loading))
            }

            DashboardState.Empty -> {
                Text(
                    text = stringResource(R.string.dashboard_empty_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.dashboard_empty_body),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onScanClick, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.nav_scan))
                }
            }

            is DashboardState.Content -> {
                Text(stringResource(R.string.dashboard_due_today),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(pluralStringResource(R.plurals.review_remaining, state.dueToday, state.dueToday))
                Text(stringResource(R.string.dashboard_streak, state.streakDays))

                if (state.vaultBlocksNewContent) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.dashboard_vault_banner, state.vaultCount),
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(
                                R.string.dashboard_scans_left,
                                state.scansLimit - state.scansUsedToday,
                                state.scansLimit,
                            ),
                        )
                        Text(stringResource(R.string.dashboard_scans_reset, state.resetLabel))
                        Button(onClick = onUpgradeClick) {
                            Text(stringResource(R.string.dashboard_upgrade_cta))
                        }
                    }
                }

                // Footer placement: below everything the student came for.
                adSlot()
            }

            is DashboardState.Failed -> {
                Text(
                    text = stringResource(state.messageRes),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.error_provider_body),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Preview(name = "Dashboard empty", showBackground = true)
@Composable
private fun DashboardEmptyPreview() {
    SmartStudyTheme { DashboardScreen(DashboardState.Empty, {}, {}) }
}

@OptIn(ExperimentalMaterial3Api::class)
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
            ),
            onUpgradeClick = {},
            onScanClick = {},
        )
    }
}
