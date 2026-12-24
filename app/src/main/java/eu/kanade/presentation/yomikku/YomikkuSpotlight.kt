package eu.kanade.presentation.yomikku

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

data class YomikkuSpotlightItem(
    val id: Long,
    val title: String,
    val subtitle: String,
    val badge: String? = null,
)

@Composable
fun YomikkuSpotlightPager(
    items: List<YomikkuSpotlightItem>,
    onItemClick: (YomikkuSpotlightItem) -> Unit,
    autoAdvance: Boolean = true,
    intervalMs: Long = 5_000L,
    modifier: Modifier = Modifier,
    backdrop: @Composable (YomikkuSpotlightItem) -> Unit = {},
) {
    if (items.isEmpty()) return

    val pagerState = rememberPagerState(pageCount = { items.size })

    LaunchedEffect(autoAdvance, items.size, intervalMs) {
        if (!autoAdvance || items.size <= 1) return@LaunchedEffect
        while (true) {
            delay(intervalMs)
            if (!pagerState.isScrollInProgress) {
                val nextPage = (pagerState.currentPage + 1) % items.size
                pagerState.animateScrollToPage(nextPage)
            }
        }
    }

    HorizontalPager(
        state = pagerState,
        contentPadding = PaddingValues(horizontal = 16.dp),
        pageSpacing = 12.dp,
        modifier = modifier,
    ) { page ->
        val item = items[page]
        YomikkuSpotlightCard(
            title = item.title,
            subtitle = item.subtitle,
            badge = item.badge,
            onClick = { onItemClick(item) },
            backdrop = { backdrop(item) },
        )
    }
}

@Composable
fun YomikkuReaderOverlay(
    progress: Float,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    Box(modifier = modifier.fillMaxSize()) {
        content()
        YomikkuLeftProgressBar(
            progress = progress,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(vertical = 24.dp),
        )
    }
}
