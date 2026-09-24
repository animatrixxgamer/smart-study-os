package com.smartstudy.app.ui.onboarding

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.smartstudy.app.R
import com.smartstudy.app.ui.theme.GradientButton
import com.smartstudy.app.ui.theme.SmartStudyTheme
import kotlinx.coroutines.launch

/** One carousel page: drawable + headline + body. Data, not five near-identical composables. */
private data class OnboardingPage(
    val imageRes: Int,
    val titleRes: Int,
    val bodyRes: Int,
)

private val pages = listOf(
    OnboardingPage(R.drawable.onboarding_1, R.string.onboard_p1_title, R.string.onboard_p1_body),
    OnboardingPage(R.drawable.onboarding_2, R.string.onboard_p2_title, R.string.onboard_p2_body),
    OnboardingPage(R.drawable.onboarding_3, R.string.onboard_p3_title, R.string.onboard_p3_body),
    OnboardingPage(R.drawable.onboarding_4, R.string.onboard_p4_title, R.string.onboard_p4_body),
)

/**
 * Onboarding carousel — four pages, swipe or tap through.
 *
 * Learn-first principle unchanged from the old single screen: no registration, no permissions
 * wall. "Skip" jumps straight to the Auth screen; "Next"/"Get Started" walks all four pages.
 */
@Composable
fun OnboardingCarouselRoute(
    onSkip: () -> Unit,
    onFinished: () -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Skip is always reachable: nobody should be forced to read marketing copy.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onSkip) {
                    Text(stringResource(R.string.onboard_carousel_skip))
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { page ->
                val content = pages[page]
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Image(
                        painter = painterResource(content.imageRes),
                        contentDescription = null, // decorative; the headline carries the meaning
                        modifier = Modifier
                            .size(280.dp)
                            .clip(CircleShape),
                    )
                    Spacer(Modifier.height(32.dp))
                    Text(
                        text = stringResource(content.titleRes),
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(content.bodyRes),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            // Page dots — also the a11y announcement of position.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 20.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(pages.size) { index ->
                    val selected = pagerState.currentPage == index
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 5.dp)
                            .size(if (selected) 10.dp else 8.dp)
                            .clip(CircleShape)
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                },
                            ),
                    )
                }
            }

            val lastPage = pagerState.currentPage == pages.size - 1
            GradientButton(
                text = stringResource(
                    if (lastPage) R.string.onboard_carousel_get_started else R.string.onboard_carousel_next,
                ),
                onClick = {
                    if (lastPage) {
                        onFinished()
                    } else {
                        scope.launch {
                            pagerState.animateScrollToPage(pagerState.currentPage + 1)
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingCarouselPreview() {
    SmartStudyTheme {
        OnboardingCarouselRoute(onSkip = {}, onFinished = {})
    }
}
