package eu.kanade.presentation.manga.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.manga.ChapterList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration.Companion.seconds

private val MaxBarWidthPerButton = 160.dp

@Composable
fun MangaChapterScrollBottomBar(
    listState: LazyListState,
    chapterItems: List<ChapterList>,
    unreadChapterId: Long?,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val showBar by remember(listState, chapterItems) {
        derivedStateOf {
            if (chapterItems.isEmpty()) return@derivedStateOf false
            val layoutInfo = listState.layoutInfo
            val headerCount = (layoutInfo.totalItemsCount - chapterItems.size).coerceAtLeast(0)
            val firstChapterIndex = headerCount
            val lastChapterIndex = headerCount + chapterItems.size - 1
            val firstItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstChapterIndex }
            val lastItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == lastChapterIndex }
            val viewportSize = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
            val sectionFullyVisible = firstItem != null && lastItem != null &&
                firstItem.offset >= 0 && firstItem.offset + firstItem.size <= viewportSize &&
                lastItem.offset >= 0 && lastItem.offset + lastItem.size <= viewportSize
            !sectionFullyVisible &&
                (listState.canScrollBackward || listState.canScrollForward)
        }
    }

    val unreadIndex = rememberUnreadIndex(listState, chapterItems, unreadChapterId)
    val isUnreadVisible = rememberIsUnreadVisible(listState, unreadIndex)
    val isUnreadAbove = rememberIsUnreadAbove(listState, unreadIndex)

    val hasReadChapters = remember(chapterItems) {
        chapterItems.any { it is ChapterList.Item && it.chapter.read }
    }
    val hasUnreadChapters = remember(chapterItems) {
        chapterItems.any { it is ChapterList.Item && !it.chapter.read }
    }
    val firstChapterId = remember(chapterItems) {
        chapterItems.firstOrNull { it is ChapterList.Item }?.let { (it as ChapterList.Item).chapter.id }
    }
    val lastChapterId = remember(chapterItems) {
        chapterItems.lastOrNull { it is ChapterList.Item }?.let { (it as ChapterList.Item).chapter.id }
    }
    val showFirstUnread = hasReadChapters && hasUnreadChapters &&
        unreadChapterId != null && unreadChapterId != firstChapterId && unreadChapterId != lastChapterId
    val buttonCount = if (showFirstUnread) 3 else 2
    val unreadWeight by animateFloatAsState(
        targetValue = if (showFirstUnread) 1f else 0f,
        label = "firstUnreadWeight",
    )
    val barMaxWidth by animateDpAsState(
        targetValue = MaxBarWidthPerButton * buttonCount,
        label = "barMaxWidth",
    )
    val unreadRotation by animateFloatAsState(
        targetValue = if (isUnreadAbove) 180f else 0f,
        label = "firstUnreadRotation",
    )

    AnimatedVisibility(
        visible = showBar,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
    ) {
        MangaChapterScrollBottomBarContent(
            modifier = modifier,
            listState = listState,
            scope = scope,
            showFirstUnread = showFirstUnread,
            unreadWeight = unreadWeight,
            barMaxWidth = barMaxWidth,
            unreadRotation = unreadRotation,
            unreadIndex = unreadIndex,
            isUnreadVisible = isUnreadVisible,
            chapterItems = chapterItems,
            unreadChapterId = unreadChapterId,
        )
    }
}

@Composable
private fun MangaChapterScrollBottomBarContent(
    modifier: Modifier,
    listState: LazyListState,
    scope: CoroutineScope,
    showFirstUnread: Boolean,
    unreadWeight: Float,
    barMaxWidth: Dp,
    unreadRotation: Float,
    unreadIndex: Int?,
    isUnreadVisible: Boolean,
    chapterItems: List<ChapterList>,
    unreadChapterId: Long?,
) {
    val currentChapterItemsState = rememberUpdatedState(chapterItems)
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large.copy(
            bottomEnd = ZeroCornerSize,
            bottomStart = ZeroCornerSize,
        ),
        color = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(
                    WindowInsets.navigationBars
                        .only(WindowInsetsSides.Bottom)
                        .asPaddingValues(),
                )
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = barMaxWidth)
                    .fillMaxWidth(),
            ) {
                ScrollBarButton(
                    icon = Icons.Outlined.VerticalAlignTop,
                    title = stringResource(KMR.strings.action_scroll_to_top),
                    enabled = listState.canScrollBackward,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch { listState.animateScrollToItem(0) }
                    },
                )
                Box(
                    modifier = Modifier.weight(unreadWeight.coerceAtLeast(0.0001f)),
                    contentAlignment = Alignment.Center,
                ) {
                    ScrollBarButton(
                        icon = Icons.Outlined.ArrowDownward,
                        title = stringResource(KMR.strings.action_scroll_to_next_unread),
                        enabled = showFirstUnread && unreadIndex != null && !isUnreadVisible,
                        modifier = Modifier.alpha(unreadWeight),
                        rotation = unreadRotation,
                        onClick = {
                            scope.launch { scrollToUnread(listState, { currentChapterItemsState.value }, unreadChapterId) }
                        },
                    )
                }
                ScrollBarButton(
                    icon = Icons.Outlined.VerticalAlignBottom,
                    title = stringResource(KMR.strings.action_scroll_to_bottom),
                    enabled = listState.canScrollForward,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val lastIndex = listState.layoutInfo.totalItemsCount - 1
                        if (lastIndex < 0) return@ScrollBarButton
                        scope.launch { listState.animateScrollToItem(lastIndex) }
                    },
                )
            }
        }
    }
}

@Composable
private fun rememberUnreadIndex(
    listState: LazyListState,
    chapterItems: List<ChapterList>,
    unreadChapterId: Long?,
): Int? = remember(listState, chapterItems, unreadChapterId) {
    derivedStateOf {
        val chapterId = unreadChapterId ?: return@derivedStateOf null
        val index = chapterItems.indexOfFirst { it is ChapterList.Item && it.chapter.id == chapterId }
        if (index == -1) return@derivedStateOf null
        val headerCount = (listState.layoutInfo.totalItemsCount - chapterItems.size).coerceAtLeast(0)
        headerCount + index
    }
}.value

@Composable
private fun rememberIsUnreadVisible(
    listState: LazyListState,
    unreadIndex: Int?,
): Boolean = remember(listState, unreadIndex) {
    derivedStateOf {
        val index = unreadIndex ?: return@derivedStateOf false
        listState.layoutInfo.visibleItemsInfo.any { it.index == index }
    }
}.value

@Composable
private fun rememberIsUnreadAbove(
    listState: LazyListState,
    unreadIndex: Int?,
): Boolean = remember(listState, unreadIndex) {
    derivedStateOf {
        val index = unreadIndex ?: return@derivedStateOf false
        val layoutInfo = listState.layoutInfo
        val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        if (item != null) {
            val viewportCenter = layoutInfo.viewportStartOffset +
                (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset) / 2
            item.offset + item.size / 2 < viewportCenter
        } else {
            val firstVisibleIndex = layoutInfo.visibleItemsInfo.firstOrNull()?.index ?: 0
            index < firstVisibleIndex
        }
    }
}.value

private suspend fun scrollToUnread(
    listState: LazyListState,
    getChapterItems: () -> List<ChapterList>,
    unreadChapterId: Long?,
) {
    val chapterId = unreadChapterId ?: return
    val chapterItems = getChapterItems()
    val index = chapterItems.indexOfFirst { it is ChapterList.Item && it.chapter.id == chapterId }
    if (index == -1) return
    val headerCount = (listState.layoutInfo.totalItemsCount - chapterItems.size).coerceAtLeast(0)
    val layoutInfo = listState.layoutInfo
    val viewportHeight =
        (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).coerceAtLeast(0)
    val itemHeight = layoutInfo.visibleItemsInfo
        .firstOrNull { it.index == headerCount + index }
        ?.size
        ?: 0
    val scrollOffset = -(viewportHeight - itemHeight) / 2
    listState.animateScrollToItem(headerCount + index, scrollOffset)
}

@Composable
private fun ScrollBarButton(
    icon: ImageVector,
    title: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    rotation: Float = 0f,
) {
    val haptic = LocalHapticFeedback.current
    var showTitle by remember { mutableStateOf(false) }
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }

    LaunchedEffect(showTitle) {
        if (showTitle) {
            delay(1.seconds)
            showTitle = false
        }
    }

    Box(
        modifier = modifier
            .size(48.dp)
            .combinedClickable(
                enabled = enabled,
                interactionSource = null,
                indication = ripple(bounded = false),
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    showTitle = true
                },
                onClick = {
                    showTitle = false
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = contentColor,
                modifier = Modifier.graphicsLayer { rotationZ = rotation },
            )
            AnimatedVisibility(
                visible = showTitle,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                Text(
                    text = title,
                    overflow = TextOverflow.Visible,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor,
                )
            }
        }
    }
}
