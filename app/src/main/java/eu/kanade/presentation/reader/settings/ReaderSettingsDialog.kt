package eu.kanade.presentation.reader.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import eu.kanade.presentation.components.TabbedDialog
import eu.kanade.presentation.components.TabbedDialogPaddings
import eu.kanade.presentation.reader.components.SpringLoadedSliderPreview
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun ReaderSettingsDialog(
    onDismissRequest: () -> Unit,
    onShowMenus: () -> Unit,
    onHideMenus: () -> Unit,
    screenModel: ReaderSettingsScreenModel,
    // KMK -->
    onPreviewChanged: (SpringLoadedSliderPreview) -> Unit = {},
    initialSliderPosition: ReaderPreferences.SpringLoadedSliderPosition? = null,
    onInitialSliderPositionConsumed: () -> Unit = {},
    onStartDragPosition: (ReaderPreferences.SpringLoadedSliderPosition) -> Unit = {},
    // KMK <--
) {
    val tabTitles = persistentListOf(
        stringResource(MR.strings.pref_category_reading_mode),
        stringResource(MR.strings.pref_category_general),
        stringResource(MR.strings.custom_filter),
    )
    val pagerState = rememberPagerState { tabTitles.size }
    // KMK -->
    var sliderPreview by remember {
        mutableStateOf<SpringLoadedSliderPreview>(SpringLoadedSliderPreview.None)
    }
    val isAdjustingSlider = sliderPreview != SpringLoadedSliderPreview.None
    val currentOnPreviewChanged by rememberUpdatedState(onPreviewChanged)

    LaunchedEffect(sliderPreview) {
        currentOnPreviewChanged(sliderPreview)
    }
    DisposableEffect(Unit) {
        onDispose { currentOnPreviewChanged(SpringLoadedSliderPreview.None) }
    }

    val sheetBgAlpha by animateFloatAsState(
        targetValue = if (isAdjustingSlider) 0f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "readerSettingsSheetBgAlpha",
    )
    val tabBarAlpha by animateFloatAsState(
        targetValue = if (isAdjustingSlider) 0f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "readerSettingsTabBarAlpha",
    )
    val baseContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh

    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage != 0) {
            sliderPreview = SpringLoadedSliderPreview.None
        }
    }
    // KMK <--

    BoxWithConstraints {
        TabbedDialog(
            modifier = Modifier.heightIn(max = maxHeight * 0.75f),
            onDismissRequest = {
                sliderPreview = SpringLoadedSliderPreview.None
                onDismissRequest()
                onShowMenus()
            },
            tabTitles = tabTitles,
            pagerState = pagerState,
            // KMK -->
            containerColor = baseContainerColor.copy(alpha = baseContainerColor.alpha * sheetBgAlpha),
            tabBarAlpha = tabBarAlpha,
            // KMK <--
        ) { page ->
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window

            LaunchedEffect(pagerState.currentPage, isAdjustingSlider) {
                if (pagerState.currentPage == 2) {
                    window?.setDimAmount(0f)
                    onHideMenus()
                } else {
                    window?.setDimAmount(if (isAdjustingSlider) 0f else 0.5f)
                    onShowMenus()
                }
            }

            Column(
                modifier = Modifier
                    .padding(vertical = TabbedDialogPaddings.Vertical)
                    .verticalScroll(rememberScrollState()),
            ) {
                when (page) {
                    0 -> ReadingModePage(
                        screenModel = screenModel,
                        onPreviewChanged = { sliderPreview = it },
                        initialSliderPosition = initialSliderPosition,
                        onInitialSliderPositionConsumed = onInitialSliderPositionConsumed,
                        onStartDragPosition = onStartDragPosition,
                    )
                    1 -> GeneralPage(screenModel)
                    2 -> ColorFilterPage(screenModel)
                }
            }
        }
    }
}
