package com.smartstudy.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import javax.inject.Inject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

import com.smartstudy.app.ui.navigation.navigateAsTabSwitch
import com.smartstudy.app.ui.navigation.navigateWithSlide
import com.smartstudy.app.ui.navigation.slideEnterTransition
import com.smartstudy.app.ui.navigation.slideExitTransition
import com.smartstudy.app.ui.navigation.slidePopEnterTransition
import com.smartstudy.app.ui.navigation.slidePopExitTransition
import com.smartstudy.app.data.repo.DashboardSnapshot
import com.smartstudy.app.data.study.StudyMode
import com.smartstudy.app.ui.ads.RewardedScanRoute
import com.smartstudy.app.ui.dashboard.DashboardViewModel
import com.smartstudy.app.ui.paywall.PaywallReason
import com.smartstudy.app.ui.paywall.PaywallRoute
import com.smartstudy.app.ui.review.ReviewRoute
import com.smartstudy.app.ui.solver.SolverRoute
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

    @Inject
    lateinit var accountStore: com.smartstudy.app.data.auth.AccountStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Bridges Theme.Retain.Starting (system splash with the R logo) to Theme.SmartStudy.
        installSplashScreen()
        enableEdgeToEdge()
        setContent {
            // AppRoot owns the theme (see Settings); wrapping here too would ignore the
            // student's palette for the first composition.
            AppRoot()
        }
    }
}

/**
 * Destinations as data, so deep links and analytics names come from one place.
 *
 * [tabRoute] is what the bottom bar navigates to when [route] carries arguments: tab switching
 * must never navigate to the literal pattern (`review?subjectId={subjectId}`), while the
 * `selected` check still compares against the full route the graph registered.
 */
enum class Destination(val route: String, val tabRoute: String = route) {
    /** Animated brand splash; always the start destination, decides where to go next. */
    SPLASH("splash"),

    /** Four-page carousel; shown on first launch only. */
    ONBOARDING("onboarding"),

    /** Mandatory sign-in gate before the main app. */
    AUTH("auth"),

    DASHBOARD("dashboard"),

    /** Photo/typed problem solver. Replaced the old OCR scan tab. */
    SOLVER("solver"),

    /**
     * Spaced repetition over everything due. Carries an optional subject so the Practice hub can
     * open a subject-only session on the same tab; the tab itself navigates with no argument.
     */
    REVIEW("review?subjectId={subjectId}", tabRoute = "review"),
    TUTOR("tutor"),

    /** Practice hub: pick a subject, pick Quiz / Exam / CBT, start a session. */
    PRACTICE("practice"),

    /**
     * Real exam practice: board timing, imported past papers, board-paced runs. `retakeMock`
     * makes a finished mock restart at once from its stored subjects instead of only opening
     * the hub card.
     */
    EXAM("exam?retakeMock={retakeMock}", tabRoute = "exam"),

    /**
     * Multiple-choice run over one subject, generated from that subject's material. Full-screen
     * rather than a tab: it is a run with a beginning, a score and an end. Carries the mode
     * (QUIZ / EXAM / CBT) so the session knows whether to run a clock and hide the answers, and
     * the board whose real paper supplies the pace.
     */
    QUIZ_SESSION("quiz?subjectId={subjectId}&mode={mode}&board={board}"),

    /** The last completed attempt plus the "send mistakes to the Vault" action. */
    QUIZ_RESULTS("quiz_results?subjectId={subjectId}"),

    /** Every finished quiz run for one subject, each with its score and a retake. */
    QUIZ_HISTORY("quiz_history?subjectId={subjectId}"),

    /**
     * Full-screen route, deliberately not a bottom-bar tab. Carries why it opened so the screen
     * can name the limit the student actually hit instead of showing one generic pitch.
     */
    PAYWALL("paywall?reason={reason}"),

    /** Mistake Vault: opened from the dashboard banner, full-screen with back. */
    VAULT("vault"),

    /** About: identity, version, developer contact, privacy/terms. */
    ABOUT("about"),

    /** Theme, accent colour, country and exam. Full-screen, reached from the dashboard gear. */
    SETTINGS("settings"),

    /** Voice Notes → Flashcards: record a lecture, transcribe on-device, generate. */
    VOICE_NOTES("voice_notes"),
}

/** Paywall route plus its reason, built from the single route definition above. */
private fun paywallRoute(reason: PaywallReason): String =
    Destination.PAYWALL.route.replace("{reason}", reason.name)

/** Bottom-bar tabs only: full-screen destinations are navigated to, never tabbed. */
private val bottomTabs = listOf(Destination.DASHBOARD, Destination.SOLVER, Destination.REVIEW, Destination.EXAM, Destination.TUTOR)

private data class TabVisual(val filled: ImageVector, val outlined: ImageVector, val labelRes: Int)

/**
 * True while the gate screens (splash / carousel / auth) are on top: the bottom bar must hide
 * so the funnel feels like its own flow, not tabs with a copy layer.
 */
private val gateRoutes = setOf(Destination.SPLASH.route, Destination.ONBOARDING.route, Destination.AUTH.route)

@Composable
fun AppRoot() {
    // Appearance lives here, above everything: light/dark and the accent palette come from
    // Settings, so the first frame already matches the student's choice.
    val settingsViewModel: com.smartstudy.app.ui.settings.SettingsViewModel = hiltViewModel()
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
    // Live motion is gated once here: LocalMotionEnabled follows the system animator scale
    // and the student's own "reduce motion" setting, and the loop arbiter keeps at most one
    // looping animation running across the app.
    com.smartstudy.app.ui.animation.ProvideMotion(
        inAppReduceMotion = settings.reduceMotion,
        forceMotion = settings.forceMotion,
    ) {
        SmartStudyTheme(themeMode = settings.themeMode, palette = settings.palette) {
            AppRootContent()
        }
    }
}

@Composable
private fun AppRootContent() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    // Learn-first gate: the dashboard hides the study numbers until the first scan succeeded
    // (tracked in DashboardViewModel via OnboardingStore). "I'll explore first" lands on the
    // same gated dashboard — value is still in front of them, one tap away.
    val dashboardViewModel: DashboardViewModel = hiltViewModel()

    // The splash reads two flags once: seen-onboarding → carousel vs skip; signed-in → auth vs
    // dashboard. Both are tri-state until DataStore/Firebase answer, so a slow cold start
    // never routes on a guessed default.
    val onboardedSeen by dashboardViewModel.hasSeenOnboarding.collectAsStateWithLifecycle()
    val signedIn by dashboardViewModel.signedIn.collectAsStateWithLifecycle()
    val flagsReady = onboardedSeen != null && signedIn != null
    val activity = androidx.compose.ui.platform.LocalContext.current as? MainActivity

    // Android 13+ gates notifications behind POST_NOTIFICATIONS at runtime. Ask exactly once,
    // and only once the user is actually in the app (signed in) — that's when "study
    // reminders" means something. Declining is fine; nothing else in the app depends on it.
    val context = androidx.compose.ui.platform.LocalContext.current
    var askedNotifications by remember { mutableStateOf(false) }
    val notificationLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { /* result ignored — notifications are optional */ }
    LaunchedEffect(signedIn) {
        if (signedIn == true && !askedNotifications) {
            askedNotifications = true
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                notificationLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Auth guard: a signed-out user can never sit on a main-app route. Fires whenever the
    // Firebase session disappears (sign-out, revoked token, cleared data).
    LaunchedEffect(flagsReady, signedIn) {
        if (flagsReady && signedIn == false) {
            val onGate = gateRoutes.contains(currentDestination?.route)
            if (!onGate) {
                navController.navigate(Destination.AUTH.route) {
                    popUpTo(0) { inclusive = true }
                }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (currentDestination?.route !in gateRoutes) {
                // Floating and curved, not a full-width rectangle glued to the screen edge.
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(30.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 3.dp,
                    shadowElevation = 10.dp,
                ) {
                    NavigationBar(
                        containerColor = Color.Transparent,
                        tonalElevation = 0.dp,
                    ) {
                    bottomTabs.forEach { destination ->
                        val selected = currentDestination?.hierarchy?.any { it.route == destination.route } == true
                        val visual = when (destination) {
                            Destination.DASHBOARD -> TabVisual(Icons.Filled.Dashboard, Icons.Outlined.Dashboard, R.string.nav_dashboard)
                            Destination.SOLVER -> TabVisual(Icons.Filled.Calculate, Icons.Outlined.Calculate, R.string.nav_solver)
                            Destination.REVIEW -> TabVisual(Icons.Filled.Style, Icons.Outlined.Style, R.string.nav_review)
                            Destination.EXAM -> TabVisual(Icons.Filled.Timer, Icons.Outlined.Timer, R.string.nav_exam)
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
                                // Tab switches fade; screen pushes slide (see Transitions.kt).
                                navController.navigateAsTabSwitch(destination.tabRoute) {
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
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Destination.SPLASH.route,
            modifier = Modifier.padding(padding),
            enterTransition = slideEnterTransition,
            exitTransition = slideExitTransition,
            popEnterTransition = slidePopEnterTransition,
            popExitTransition = slidePopExitTransition,
        ) {
            composable(Destination.SPLASH.route) {
                // Animation done → flag `navigating`; navigation itself waits for the DataStore
                // + auth flags so a slow cold start never routes on a guessed default.
                var navigating by remember { mutableStateOf(false) }
                com.smartstudy.app.ui.splash.SplashScreen(
                    onFinished = { navigating = true },
                )
                LaunchedEffect(navigating, flagsReady) {
                    if (navigating && flagsReady) {
                        val target = when {
                            onboardedSeen == false -> Destination.ONBOARDING.route
                            signedIn == false -> Destination.AUTH.route
                            else -> Destination.DASHBOARD.route
                        }
                        navController.navigate(target) {
                            popUpTo(Destination.SPLASH.route) { inclusive = true }
                        }
                    }
                }
            }
            composable(Destination.ONBOARDING.route) {
                // Finishing or skipping both persist the flag: the carousel is a one-time funnel.
                val onboardingDone: () -> Unit = {
                    dashboardViewModel.markOnboardingSeen()
                    navController.navigate(Destination.AUTH.route) {
                        popUpTo(Destination.ONBOARDING.route) { inclusive = true }
                    }
                }
                com.smartstudy.app.ui.onboarding.OnboardingCarouselRoute(
                    onSkip = onboardingDone,
                    onFinished = onboardingDone,
                )
            }
            composable(Destination.AUTH.route) {
                val authViewModel: com.smartstudy.app.ui.auth.AuthViewModel = hiltViewModel()
                androidx.compose.runtime.LaunchedEffect(activity) {
                    activity?.let { authViewModel.attachActivity(it) }
                }
                com.smartstudy.app.ui.auth.AuthRoute(
                    viewModel = authViewModel,
                    onSignedIn = {
                        navController.navigate(Destination.DASHBOARD.route) {
                            popUpTo(0) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable(Destination.DASHBOARD.route) {
                DashboardRoute(
                    viewModel = dashboardViewModel,
                    onSolve = { navController.navigateWithSlide(Destination.SOLVER.route) },
                    onUpgrade = { navController.navigateWithSlide(paywallRoute(PaywallReason.UPGRADE)) },
                    onOpenVault = { navController.navigateWithSlide(Destination.VAULT.route) },
                    onOpenAbout = { navController.navigateWithSlide(Destination.ABOUT.route) },
                    onOpenVoiceNotes = { navController.navigateWithSlide(Destination.VOICE_NOTES.route) },
                    onOpenSettings = { navController.navigateWithSlide(Destination.SETTINGS.route) },
                    onOpenPractice = { navController.navigateWithSlide(Destination.EXAM.tabRoute) },
                )
            }
            composable(Destination.PRACTICE.route) {
                com.smartstudy.app.ui.exam.ExamRoute(
                    onBack = { navController.popBackStack() },
                    onHistory = { subjectId ->
                        navController.navigateWithSlide("quiz_history?subjectId=$subjectId")
                    },
                    onStart = { subjectId, mode, boardId, quizId, attemptId ->
                        // All three modes are real multiple-choice runs written from the
                        // subject's own material. Exam and CBT additionally run at the student's
                        // real paper pace and hide the answers until the clock ends.
                        navController.navigateWithSlide(
                            "quiz?subjectId=$subjectId&mode=${mode.name}&board=$boardId" +
                                "&quizId=${quizId.orEmpty()}&attemptId=${attemptId.orEmpty()}",
                        )
                    },
                    onScan = {
                        navController.navigateAsTabSwitch(Destination.SOLVER.route) {
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable(
                route = Destination.EXAM.route,
                arguments = listOf(
                    navArgument("retakeMock") {
                        type = NavType.BoolType
                        defaultValue = false
                    },
                ),
            ) { entry ->
                com.smartstudy.app.ui.exam.ExamRoute(
                    retakeMock = entry.arguments?.getBoolean("retakeMock") == true,
                    onBack = { navController.popBackStack() },
                    onHistory = { subjectId ->
                        navController.navigateWithSlide("quiz_history?subjectId=$subjectId")
                    },
                    onStart = { subjectId, mode, boardId, quizId, attemptId ->
                        navController.navigateWithSlide(
                            "quiz?subjectId=$subjectId&mode=${mode.name}&board=$boardId" +
                                "&quizId=${quizId.orEmpty()}&attemptId=${attemptId.orEmpty()}",
                        )
                    },
                    onScan = {
                        navController.navigateAsTabSwitch(Destination.SOLVER.route) {
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable(
                route = Destination.QUIZ_SESSION.route,
                arguments = listOf(
                    navArgument("subjectId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument("mode") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = StudyMode.QUIZ.name
                    },
                    navArgument("board") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = ""
                    },
                    navArgument("quizId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument("attemptId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                val quizSubjectId = entry.arguments?.getString("subjectId").orEmpty()
                com.smartstudy.app.ui.quiz.QuizSessionRoute(
                    onBack = { navController.popBackStack() },
                    onFinished = {
                        // The session screen is popped so Back from the results returns to the
                        // Practice hub instead of a finished quiz that would redirect again.
                        navController.navigate(
                            Destination.QUIZ_RESULTS.route.replace("{subjectId}", quizSubjectId),
                        ) {
                            popUpTo(Destination.QUIZ_SESSION.route) { inclusive = true }
                        }
                    },
                    onOpenSolver = {
                        navController.navigateAsTabSwitch(Destination.SOLVER.route) {
                            launchSingleTop = true
                        }
                    },
                    onUpgrade = {
                        navController.navigateWithSlide(paywallRoute(PaywallReason.QUOTA_EXHAUSTED))
                    },
                )
            }
            composable(
                route = Destination.QUIZ_HISTORY.route,
                arguments = listOf(
                    navArgument("subjectId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                val historySubjectId = entry.arguments?.getString("subjectId").orEmpty()
                com.smartstudy.app.ui.quiz.QuizHistoryRoute(
                    onBack = { navController.popBackStack() },
                    onRetake = { mode ->
                        if (historySubjectId.isBlank()) {
                            navController.popBackStack()
                        } else {
                            navController.navigateWithSlide(
                                "quiz?subjectId=$historySubjectId&mode=${mode.name}",
                            )
                        }
                    },
                )
            }
            composable(
                route = Destination.QUIZ_RESULTS.route,
                arguments = listOf(
                    navArgument("subjectId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                val quizSubjectId = entry.arguments?.getString("subjectId").orEmpty()
                com.smartstudy.app.ui.quiz.QuizResultsRoute(
                    onRetake = {
                        if (quizSubjectId.isBlank()) {
                            navController.popBackStack()
                        } else if (quizSubjectId == com.smartstudy.app.data.exam.MockPaper.SUBJECT_ID) {
                            // A mock has no single subject to re-run: the hub rebuilds the same
                            // four subjects at the real JAMB pace and starts it straight away.
                            navController.navigateWithSlide("${Destination.EXAM.tabRoute}?retakeMock=true") {
                                // Drops the finished run and the old hub, so Back from the new
                                // mock does not land on either.
                                popUpTo(Destination.EXAM.route) { inclusive = true }
                            }
                        } else {
                            navController.navigate(
                                "quiz?subjectId=$quizSubjectId&mode=${StudyMode.QUIZ.name}",
                            ) {
                                popUpTo(Destination.QUIZ_RESULTS.route) { inclusive = true }
                            }
                        }
                    },
                    onReviewMissed = {
                        if (quizSubjectId.isNotBlank()) {
                            navController.navigateWithSlide("review?subjectId=$quizSubjectId")
                        }
                    },
                )
            }
            composable(Destination.VAULT.route) {
                com.smartstudy.app.ui.vault.VaultRoute(onBack = { navController.popBackStack() })
            }
            composable(Destination.ABOUT.route) {
                com.smartstudy.app.ui.about.AboutRoute(onBack = { navController.popBackStack() })
            }
            composable(Destination.SETTINGS.route) {
                com.smartstudy.app.ui.settings.SettingsRoute(onBack = { navController.popBackStack() })
            }
            composable(
                route = Destination.REVIEW.route,
                arguments = listOf(
                    navArgument("subjectId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                ReviewRoute(
                    onUpgrade = {
                        navController.navigateWithSlide(paywallRoute(PaywallReason.FLASHCARD_EXPORT))
                    },
                    subjectId = entry.arguments?.getString("subjectId"),
                )
            }
            composable(Destination.SOLVER.route) {
                // The quota-blocked screen has nowhere else to send a student who wants to upgrade.
                SolverRoute(
                    onUpgrade = {
                        navController.navigateWithSlide(paywallRoute(PaywallReason.QUOTA_EXHAUSTED))
                    },
                )
            }
            composable(Destination.TUTOR.route) {
                com.smartstudy.app.ui.tutor.TutorRoute(
                    onUpgrade = {
                        navController.navigateWithSlide(paywallRoute(PaywallReason.AI_TUTOR))
                    },
                )
            }
            composable(Destination.VOICE_NOTES.route) {
                com.smartstudy.app.ui.voicenotes.VoiceNotesRoute(onBack = { navController.popBackStack() })
            }
            composable(
                route = Destination.PAYWALL.route,
                arguments = listOf(
                    navArgument("reason") {
                        type = NavType.StringType
                        defaultValue = PaywallReason.UPGRADE.name
                    },
                ),
            ) { entry ->
                // Unknown/missing reasons fall back to the plain upsell pitch, never a crash.
                val reason = entry.arguments?.getString("reason")
                    ?.let { name -> PaywallReason.entries.firstOrNull { it.name == name } }
                    ?: PaywallReason.UPGRADE
                PaywallRoute(
                    reason = reason,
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
    onSolve: () -> Unit,
    onUpgrade: () -> Unit,
    onOpenVault: () -> Unit,
    onOpenAbout: () -> Unit = {},
    onOpenVoiceNotes: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenPractice: () -> Unit = {},
) {
    // Scans are consumed in the Solver, not here, so the card's numbers go stale the moment the
    // student leaves this tab. Re-reading on every resume keeps "N of M solves left" (and the
    // earn-more offer that depends on it) true when they come back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshQuota() }

    // Account sheet state (identity, clear chat, sign out, debug premium toggle).
    var accountSheetVisible by remember { mutableStateOf(false) }
    // Rewarded-scan sheet: opened from the quota card once the free solves are gone.
    var rewardedSheetVisible by remember { mutableStateOf(false) }
    val simulatePremium by viewModel.simulatePremium.collectAsStateWithLifecycle()
    val region by viewModel.region.collectAsStateWithLifecycle()
    com.smartstudy.app.ui.account.AccountSheet(
        visible = accountSheetVisible,
        isDebug = com.smartstudy.app.BuildConfig.DEBUG,
        simulatePremium = simulatePremium,
        signedInName = viewModel.account.collectAsStateWithLifecycle().value?.displayName,
        region = region,
        onDismiss = { accountSheetVisible = false },
        actions = com.smartstudy.app.ui.account.AccountSheetActions(
            onSignOut = viewModel::signOut,
            onClearChatHistory = viewModel::clearChatHistory,
            onSimulatePremiumChanged = viewModel::setSimulatePremium,
            onDeleteAccount = viewModel::deleteAccount,
            onCountryChanged = viewModel::setCountry,
            onExamBoardChanged = viewModel::setExamBoard,
            onOpenSettings = onOpenSettings,
        ),
    )
    // The activity-scoped store is bridged into a screen-level manager: Credential Manager's
    // getCredentialAsync needs an Activity, while everything data-ish lives in ViewModels.
    val activity = androidx.compose.ui.platform.LocalContext.current as? MainActivity
    val signInManager = remember(activity) {
        activity?.let { com.smartstudy.app.data.auth.GoogleSignInManager(it, it.accountStore) }
    }
    // The ad slot is injected rather than rendered inside `DashboardScreen` so that screen stays
    // pure and previewable, and the placement decision is made once, in one place. Until consent
    // resolves and the entitlement is known, pass nothing: an ad must never appear before the
    // student's consent state is settled or for a paying student.
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val gating by viewModel.vaultGating.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val exam by viewModel.exam.collectAsStateWithLifecycle()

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
        exam = exam,
        // Country-specific papers offered as one-tap name suggestions in the exam dialog.
        examSuggestions = region?.examSuggestions ?: emptyList(),
        onSetExam = viewModel::setExam,
        onUpgradeClick = onUpgrade,
        onEarnScans = { rewardedSheetVisible = true },
        onSolveClick = onSolve,
        onOpenVault = onOpenVault,
        onOpenAbout = onOpenAbout,
        onOpenVoiceNotes = onOpenVoiceNotes,
        onOpenSettings = onOpenSettings,
        onOpenPractice = onOpenPractice,
        onOpenAccount = { accountSheetVisible = true },
        account = viewModel.account.collectAsStateWithLifecycle().value,
        onSignIn = { signInManager?.signIn(onResult = viewModel::onSignInResult) },
        authEvents = viewModel.authEvents,
        adSlot = {},
    )

    // Mounted here, next to the one place the free limit is shown, so a blocked student has a
    // way forward that is not only "pay". Closing re-reads the server quota, so a credit that
    // landed while the ad was playing appears on the card immediately.
    if (rewardedSheetVisible) {
        RewardedScanRoute(
            onUpgrade = {
                rewardedSheetVisible = false
                onUpgrade()
            },
            onDismiss = {
                rewardedSheetVisible = false
                viewModel.refreshQuota()
            },
        )
    }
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
    exam: com.smartstudy.app.data.exam.ExamTarget? = null,
    examSuggestions: List<String> = emptyList(),
    onSetExam: (String, java.time.LocalDate) -> Unit = { _, _ -> },
    onUpgradeClick: () -> Unit,
    /** Opens the rewarded-ad offer; shown by the quota card when no free solves remain. */
    onEarnScans: () -> Unit = {},
    onSolveClick: () -> Unit,
    onOpenVault: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenVoiceNotes: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenPractice: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
    account: com.smartstudy.app.data.auth.AccountProfile? = null,
    onSignIn: () -> Unit = {},
    authEvents: kotlinx.coroutines.flow.Flow<com.smartstudy.app.ui.dashboard.DashboardViewModel.AuthUiEvent>? = null,
    /**
     * The only ad surface on this screen, and it sits **after** the student's own content (due
     * count, streak, quota) so study information always has visual priority. Empty by default so
     * previews and tests render the screen without an ad.
     */
    adSlot: @Composable () -> Unit = {},
) {
    var authNotice by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        authEvents?.collect { event ->
            authNotice = when (event) {
                com.smartstudy.app.ui.dashboard.DashboardViewModel.AuthUiEvent.Unavailable -> R.string.auth_sign_in_unavailable
                com.smartstudy.app.ui.dashboard.DashboardViewModel.AuthUiEvent.Failed -> R.string.auth_error
                else -> null
            }
        }
    }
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
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onOpenAccount) {
                Icon(
                    Icons.Outlined.AccountCircle,
                    contentDescription = stringResource(R.string.cd_avatar),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(
                    Icons.Outlined.Settings,
                    contentDescription = stringResource(R.string.cd_settings),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onOpenAbout) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = stringResource(R.string.about_title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
                    text = stringResource(R.string.dashboard_solver_cta),
                    icon = Icons.Outlined.Calculate,
                    onClick = onSolveClick,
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

                // Account row: quiet sign-in prompt when signed out; identity + sync hint when in.
                AccountRow(
                    account = account,
                    onSignIn = onSignIn,
                    modifier = Modifier.enterAnimation(4),
                )

                authNotice?.let { notice ->
                    Text(
                        text = stringResource(notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.enterAnimation(4),
                    )
                }

                if (state.vaultBlocksNewContent) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .enterAnimation(4),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        ),
                        onClick = onOpenVault,
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(R.string.dashboard_vault_banner, state.vaultCount),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = stringResource(R.string.vault_banner_cta),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }

                com.smartstudy.app.ui.exam.ExamCountdownCard(
                    exam = exam,
                    today = java.time.LocalDate.now(),
                    suggestions = examSuggestions,
                    onSetExam = onSetExam,
                    modifier = Modifier.enterAnimation(5),
                )

                // Quota: honest numbers, a bar that fills as scans are used, and the premium
                // escape hatch — an upsell must explain the limit, not just dangle the paywall.
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .enterAnimation(6),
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
                        // Out of solves: offer the ad-funded way out right here, before the paid
                        // one. Premium stays visible below — ads are never the only escape.
                        if (state.scansLimit - state.scansUsedToday <= 0) {
                            TextButton(onClick = onEarnScans) {
                                Icon(
                                    Icons.Outlined.PlayCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.dashboard_earn_scans_cta),
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                        }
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

                // Practice: the deliberate route into quiz / CBT / exam runs. Sits above the
                // scan CTA because "I have a paper tomorrow" is a different intention from
                // "help me with this question".
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .enterAnimation(7),
                    onClick = onOpenPractice,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Timer,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.dashboard_practice_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.dashboard_practice_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = stringResource(R.string.dashboard_practice_cta),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                GradientButton(
                    text = stringResource(R.string.dashboard_solver_cta),
                    icon = Icons.Outlined.Calculate,
                    onClick = onSolveClick,
                    modifier = Modifier.enterAnimation(7),
                )

                // Secondary capture path: record a lecture, get flashcards. An outlined quiet
                // action beside the primary scan CTA keeps one obvious main path.
                OutlinedButton(
                    onClick = onOpenVoiceNotes,
                    modifier = Modifier
                        .fillMaxWidth()
                        .enterAnimation(7),
                ) {
                    Icon(
                        Icons.Outlined.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.voice_notes_cta),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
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
    SmartStudyTheme { DashboardScreen(DashboardState.Empty, onUpgradeClick = {}, onSolveClick = {}) }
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
            onSolveClick = {},
        )
    }
}

/**
 * One quiet row for identity: a gradient sign-in button when signed out, the profile + sync hint
 * when signed in. Kept below the study numbers — motivation first, account plumbing second.
 */
@Composable
private fun AccountRow(
    account: com.smartstudy.app.data.auth.AccountProfile?,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (account == null) {
        GradientButton(
            text = stringResource(R.string.account_sign_in),
            icon = Icons.Outlined.AccountCircle,
            onClick = onSignIn,
            modifier = modifier,
        )
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Outlined.WorkspacePremium,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Column {
                Text(
                    text = stringResource(
                        R.string.account_signed_in_as,
                        account.displayName ?: account.email ?: account.uid,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(R.string.account_sync_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
