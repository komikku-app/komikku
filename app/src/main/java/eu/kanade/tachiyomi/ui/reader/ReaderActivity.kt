package eu.kanade.tachiyomi.ui.reader

import android.Manifest
import android.annotation.SuppressLint
import android.app.assist.AssistContent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.View.LAYER_TYPE_HARDWARE
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.core.graphics.Insets
import androidx.core.net.toUri
import androidx.core.transition.doOnEnd
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import com.google.android.material.transition.platform.MaterialContainerTransform
import com.hippo.unifile.UniFile
import eu.kanade.core.util.ifSourcesLoaded
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.domain.manga.model.readingMode
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.reader.ChapterListDialog
import eu.kanade.presentation.reader.DisplayRefreshHost
import eu.kanade.presentation.reader.OrientationSelectDialog
import eu.kanade.presentation.reader.ReaderContentOverlay
import eu.kanade.presentation.reader.ReaderPageActionsDialog
import eu.kanade.presentation.reader.ReaderPageIndicator
import eu.kanade.presentation.reader.ReadingModeSelectDialog
import eu.kanade.presentation.reader.appbars.NavBarType
import eu.kanade.presentation.reader.appbars.ReaderAppBars
import eu.kanade.presentation.reader.components.SliderPreviewState
import eu.kanade.presentation.reader.components.SpringLoadedPageSlider
import eu.kanade.presentation.reader.components.SpringLoadedSliderBounds
import eu.kanade.presentation.reader.components.SpringLoadedSliderDragOverlay
import eu.kanade.presentation.reader.components.SpringLoadedSliderHalfScreenGuide
import eu.kanade.presentation.reader.components.SpringLoadedSliderPreview
import eu.kanade.presentation.reader.components.computeSpringLoadedSliderBounds
import eu.kanade.presentation.reader.settings.ReaderSettingsDialog
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.coil.TachiyomiImageDecoder
import eu.kanade.tachiyomi.data.connections.discord.DiscordRPCService
import eu.kanade.tachiyomi.data.connections.discord.ReaderData
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.databinding.ReaderActivityBinding
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel.SetAsCoverResult.AddToLibraryFirst
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel.SetAsCoverResult.Error
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel.SetAsCoverResult.Success
import eu.kanade.tachiyomi.ui.reader.loader.HttpPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderProgressIndicator
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerConfig
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.VerticalPagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonViewer
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import eu.kanade.tachiyomi.util.system.isNightMode
import eu.kanade.tachiyomi.util.system.openInBrowser
import eu.kanade.tachiyomi.util.system.toShareIntent
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.view.setComposeContent
import exh.source.isEhBasedSource
import exh.util.defaultReaderType
import exh.util.mangaType
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.UrlUtils
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import androidx.compose.ui.graphics.Color as ComposeColor

class ReaderActivity : BaseActivity() {

    companion object {

        fun newIntent(context: Context, mangaId: Long?, chapterId: Long?/* SY --> */, page: Int? = null/* SY <-- */): Intent {
            return Intent(context, ReaderActivity::class.java).apply {
                putExtra("manga", mangaId)
                putExtra("chapter", chapterId)
                // SY -->
                putExtra("page", page)
                // SY <--
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }

    private val readerPreferences = Injekt.get<ReaderPreferences>()
    private val preferences = Injekt.get<BasePreferences>()

    // KMK -->
    val themeCoverBased = Injekt.get<UiPreferences>().themeCoverBased.get()
    // KMK <--

    // AM (CONNECTIONS) -->
    private val connectionsPreferences: ConnectionsPreferences = Injekt.get()
    // <-- AM (CONNECTIONS)

    lateinit var binding: ReaderActivityBinding

    val viewModel by viewModels<ReaderViewModel>()
    private var assistUrl: String? = null

    // SY -->
    private val sourceManager = Injekt.get<SourceManager>()
    // SY <--

    /**
     * Configuration at reader level, like background color or forced orientation.
     */
    private var config: ReaderConfig? = null

    private var menuToggleToast: Toast? = null
    private var readingModeToast: Toast? = null
    private val displayRefreshHost = DisplayRefreshHost()

    private val windowInsetsController by lazy { WindowInsetsControllerCompat(window, window.decorView) }

    private var loadingIndicator: ReaderProgressIndicator? = null

    var isScrollingThroughPages = false
        private set

    /**
     * Called when the activity is created. Initializes the presenter and configuration.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        registerSecureActivity(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_OPEN,
                R.anim.shared_axis_x_push_enter,
                R.anim.shared_axis_x_push_exit,
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.shared_axis_x_push_enter, R.anim.shared_axis_x_push_exit)
        }

        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        super.onCreate(savedInstanceState)

        binding = ReaderActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.setComposeOverlay()

        if (viewModel.needsInit()) {
            val manga = intent.extras?.getLong("manga", -1) ?: -1L
            val chapter = intent.extras?.getLong("chapter", -1) ?: -1L
            // SY -->
            val page = intent.extras?.getInt("page", -1).takeUnless { it == -1 }
            // SY <--
            if (manga == -1L || chapter == -1L) {
                finish()
                return
            }
            NotificationReceiver.dismissNotification(this, manga.hashCode(), Notifications.ID_NEW_CHAPTERS)

            lifecycleScope.launchNonCancellable {
                val initResult = viewModel.init(manga, chapter/* SY --> */, page/* SY <-- */)
                if (!initResult.getOrDefault(false)) {
                    val exception = initResult.exceptionOrNull() ?: IllegalStateException("Unknown err")
                    withUIContext {
                        setInitialChapterError(exception)
                    }
                }
            }
        }

        config = ReaderConfig()
        setMenuVisibility(viewModel.state.value.menuVisible)

        // EXH -->
        enableExhAutoScroll()
        // EXH <--

        // Finish when incognito mode is disabled
        preferences.incognitoMode.changes()
            .drop(1)
            .onEach { if (!it) finish() }
            .launchIn(lifecycleScope)

        viewModel.state
            .map { it.isLoadingAdjacentChapter }
            .distinctUntilChanged()
            .onEach(::setProgressDialog)
            .launchIn(lifecycleScope)

        viewModel.state
            .map { it.manga }
            .distinctUntilChanged()
            .filterNotNull()
            .onEach { updateViewer() }
            .launchIn(lifecycleScope)

        viewModel.state
            .map { it.viewerChapters }
            .distinctUntilChanged()
            .filterNotNull()
            .onEach(::setChapters)
            .launchIn(lifecycleScope)

        viewModel.eventFlow
            .onEach { event ->
                when (event) {
                    ReaderViewModel.Event.ReloadViewerChapters -> {
                        viewModel.state.value.viewerChapters?.let(::setChapters)
                    }
                    ReaderViewModel.Event.PageChanged -> {
                        displayRefreshHost.flash()
                    }
                    is ReaderViewModel.Event.SetOrientation -> {
                        setOrientation(event.orientation)
                    }
                    is ReaderViewModel.Event.SavedImage -> {
                        onSaveImageResult(event.result)
                    }
                    is ReaderViewModel.Event.ShareImage -> {
                        onShareImageResult(event.uri, event.page /* SY --> */, event.secondPage /* SY <-- */)
                    }
                    is ReaderViewModel.Event.CopyImage -> {
                        onCopyImageResult(event.uri)
                    }
                    is ReaderViewModel.Event.SetCoverResult -> {
                        onSetAsCoverResult(event.result)
                    }
                }
            }
            .launchIn(lifecycleScope)
    }

    private fun ReaderActivityBinding.setComposeOverlay(): Unit = composeOverlay.setComposeContent {
        // KMK -->
        TachiyomiTheme(
            seedColor = seedColorState().takeIf { themeCoverBased },
            typography = MaterialTheme.typography.copy(
                bodyLarge = MaterialTheme.typography.bodySmall,
            ),
        ) {
            // KMK <--
            val state by viewModel.state.collectAsState()
            val showPageNumber by readerPreferences.showPageNumber.collectAsState()
            // KMK -->
            val resolvedReadingMode = remember(state.manga, state.viewer) {
                ReadingMode.fromPreference(viewModel.getMangaReadingMode(resolveDefault = true))
            }
            val isWebtoonMode = resolvedReadingMode.type is ReadingMode.ViewerType.Webtoon
            val sliderOverlayState = rememberSpringLoadedSliderOverlayState(
                state = state,
                resolvedReadingMode = resolvedReadingMode,
                isWebtoonMode = isWebtoonMode,
            )
            // KMK <--
            val settingsScreenModel = remember {
                ReaderSettingsScreenModel(
                    readerState = viewModel.state,
                    onChangeReadingMode = viewModel::setMangaReadingMode,
                    onChangeOrientation = viewModel::setMangaOrientationType,
                )
            }

            // KMK -->
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val safeInsets = rememberReaderSafeInsets(maxWidth.value, maxHeight.value)

                if (
                    !state.menuVisible &&
                    !sliderOverlayState.isAdjustingSlider &&
                    !sliderOverlayState.isDraggingSliderPosition &&
                    showPageNumber
                ) {
                    // KMK <--
                    ReaderPageIndicator(
                        // SY -->
                        currentPage = state.currentPageText,
                        // SY <--
                        totalPages = state.totalPages,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding(),
                    )
                }

                ContentOverlay(state = state)

                AppBars(
                    state = state,
                    // KMK -->
                    forceHide = sliderOverlayState.isAdjustingSlider || sliderOverlayState.isDraggingSliderPosition,
                    // KMK <--
                )

                // KMK -->
                SpringLoadedSliderOverlay(
                    state = state,
                    overlayState = sliderOverlayState,
                    isWebtoonMode = isWebtoonMode,
                    safeInsets = safeInsets,
                )
                // KMK <--
            }

            ReaderDialogs(
                state = state,
                settingsScreenModel = settingsScreenModel,
                // KMK -->
                sliderOverlayState = sliderOverlayState,
                isWebtoonMode = isWebtoonMode,
                // KMK <--
            )
        }
    }
    // KMK -->
    private data class ReaderSafeInsets(
        val containerWidthDp: Float,
        val containerHeightDp: Float,
        val topSafeInsetDp: Float,
        val navBottomDp: Float,
        val leftSafeInsetDp: Float,
        val rightSafeInsetDp: Float,
    )

    @Composable
    private fun rememberReaderSafeInsets(
        containerWidthDp: Float,
        containerHeightDp: Float,
    ): ReaderSafeInsets {
        val density = LocalDensity.current
        val statusTopDp = with(density) { WindowInsets.statusBars.getTop(density).toDp().value }
        val cutoutTopDp = with(density) { WindowInsets.displayCutout.getTop(density).toDp().value }
        val navBottomDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp().value }
        val navLeftDp = with(density) {
            WindowInsets.navigationBars.getLeft(density, LayoutDirection.Ltr).toDp().value
        }
        val navRightDp = with(density) {
            WindowInsets.navigationBars.getRight(density, LayoutDirection.Ltr).toDp().value
        }
        val cutoutLeftDp = with(density) {
            WindowInsets.displayCutout.getLeft(density, LayoutDirection.Ltr).toDp().value
        }
        val cutoutRightDp = with(density) {
            WindowInsets.displayCutout.getRight(density, LayoutDirection.Ltr).toDp().value
        }
        return ReaderSafeInsets(
            containerWidthDp = containerWidthDp,
            containerHeightDp = containerHeightDp,
            topSafeInsetDp = maxOf(statusTopDp, cutoutTopDp, 24f),
            navBottomDp = navBottomDp,
            leftSafeInsetDp = maxOf(navLeftDp, cutoutLeftDp),
            rightSafeInsetDp = maxOf(navRightDp, cutoutRightDp),
        )
    }

    @Stable
    private class SpringLoadedSliderOverlayState {
        var isSliderInverted by mutableStateOf(false)
        var sliderPreview by mutableStateOf<SpringLoadedSliderPreview>(SpringLoadedSliderPreview.None)
        var draggingSliderPosition by mutableStateOf<ReaderPreferences.SpringLoadedSliderPosition?>(null)
        var restoreSliderPosition by mutableStateOf<ReaderPreferences.SpringLoadedSliderPosition?>(null)
        var activeDragCommit by mutableStateOf<(() -> Unit)?>(null)
        var pendingSliderModeHint by mutableStateOf<ReaderPreferences.SpringLoadedSliderPosition?>(null)
        var activeSliderModeHint by mutableStateOf<ReaderPreferences.SpringLoadedSliderPosition?>(null)
        var lastVerticalModeHint by mutableStateOf(ReaderPreferences.SpringLoadedSliderPosition.LEFT)
        var sliderModeHintToken by mutableIntStateOf(0)

        val isAdjustingSlider: Boolean
            get() = sliderPreview != SpringLoadedSliderPreview.None

        val isDraggingSliderPosition: Boolean
            get() = draggingSliderPosition != null
    }

    private fun resolveIsSliderInverted(
        invertMode: ReaderPreferences.SpringLoadedSliderInvertMode,
        resolvedReadingMode: ReadingMode,
        effectivePosition: ReaderPreferences.SpringLoadedSliderPosition,
    ): Boolean = when (invertMode) {
        ReaderPreferences.SpringLoadedSliderInvertMode.AUTO ->
            resolvedReadingMode == ReadingMode.RIGHT_TO_LEFT &&
                effectivePosition == ReaderPreferences.SpringLoadedSliderPosition.BOTTOM
        ReaderPreferences.SpringLoadedSliderInvertMode.OFF -> false
        ReaderPreferences.SpringLoadedSliderInvertMode.ON -> true
    }

    @Composable
    private fun SpringLoadedSliderToggleHintEffect(
        overlayState: SpringLoadedSliderOverlayState,
        springLoadedSlider: Boolean,
        springLoadedSliderPosition: ReaderPreferences.SpringLoadedSliderPosition,
        effectiveSliderPosition: ReaderPreferences.SpringLoadedSliderPosition,
    ) {
        var lastObservedSliderEnabled by remember { mutableStateOf(springLoadedSlider) }
        var lastObservedSliderPosition by remember { mutableStateOf(springLoadedSliderPosition) }

        LaunchedEffect(springLoadedSlider, springLoadedSliderPosition, effectiveSliderPosition) {
            val wasEnabled = lastObservedSliderEnabled
            val prevPosition = lastObservedSliderPosition
            lastObservedSliderEnabled = springLoadedSlider
            lastObservedSliderPosition = springLoadedSliderPosition

            if (!springLoadedSlider) {
                overlayState.pendingSliderModeHint = null
                overlayState.activeSliderModeHint = null
            } else if (!wasEnabled || prevPosition != springLoadedSliderPosition) {
                overlayState.pendingSliderModeHint = effectiveSliderPosition
            }
        }
    }

    @Composable
    private fun SpringLoadedSliderAutoHideHintEffect(
        overlayState: SpringLoadedSliderOverlayState,
        isOnReadingScreen: Boolean,
    ) {
        LaunchedEffect(isOnReadingScreen, overlayState.pendingSliderModeHint) {
            if (isOnReadingScreen && overlayState.pendingSliderModeHint != null) {
                val hint = overlayState.pendingSliderModeHint
                overlayState.pendingSliderModeHint = null
                overlayState.activeSliderModeHint = hint
                if (hint != null && hint != ReaderPreferences.SpringLoadedSliderPosition.BOTTOM) {
                    overlayState.lastVerticalModeHint = hint
                }
                overlayState.sliderModeHintToken++
            } else if (!isOnReadingScreen) {
                overlayState.activeSliderModeHint = null
            }
        }
        LaunchedEffect(overlayState.sliderModeHintToken) {
            if (overlayState.sliderModeHintToken == 0 || overlayState.activeSliderModeHint == null) {
                return@LaunchedEffect
            }
            delay(1350L)
            overlayState.activeSliderModeHint = null
        }
    }

    @Composable
    private fun ReaderActivity.rememberSpringLoadedSliderOverlayState(
        state: ReaderViewModel.State,
        resolvedReadingMode: ReadingMode,
        isWebtoonMode: Boolean,
    ): SpringLoadedSliderOverlayState {
        val springLoadedSlider by readerPreferences.springLoadedSlider.collectAsState()
        val springLoadedSliderPosition by readerPreferences.springLoadedSliderPosition.collectAsState()
        val effectiveSliderPosition = springLoadedSliderPosition.effectiveFor(isWebtoonMode)
        val springLoadedSliderInvertMode by readerPreferences.springLoadedSliderInvertMode.collectAsState()
        val isSliderInverted = resolveIsSliderInverted(
            invertMode = springLoadedSliderInvertMode,
            resolvedReadingMode = resolvedReadingMode,
            effectivePosition = effectiveSliderPosition,
        )
        val overlayState = remember { SpringLoadedSliderOverlayState() }
        overlayState.isSliderInverted = isSliderInverted

        SpringLoadedSliderToggleHintEffect(
            overlayState = overlayState,
            springLoadedSlider = springLoadedSlider,
            springLoadedSliderPosition = springLoadedSliderPosition,
            effectiveSliderPosition = effectiveSliderPosition,
        )
        val isSettingsDialogOpen = state.dialog is ReaderViewModel.Dialog.Settings
        val isOnReadingScreen = !state.menuVisible &&
            !isSettingsDialogOpen &&
            !overlayState.isDraggingSliderPosition &&
            !overlayState.isAdjustingSlider
        SpringLoadedSliderAutoHideHintEffect(
            overlayState = overlayState,
            isOnReadingScreen = isOnReadingScreen,
        )
        BackHandler(enabled = overlayState.isDraggingSliderPosition) {
            exitDragSliderPosition(overlayState)
        }
        LaunchedEffect(isSettingsDialogOpen) {
            if (!isSettingsDialogOpen) {
                overlayState.sliderPreview = SpringLoadedSliderPreview.None
            }
        }
        return overlayState
    }

    private fun ReaderActivity.exitDragSliderPosition(overlayState: SpringLoadedSliderOverlayState) {
        val finishedPosition = overlayState.draggingSliderPosition ?: return
        overlayState.activeDragCommit?.invoke()
        overlayState.draggingSliderPosition = null
        overlayState.restoreSliderPosition = finishedPosition
        viewModel.openSettingsDialog()
        setMenuVisibility(true)
    }

    private fun sliderAlignmentFor(
        position: ReaderPreferences.SpringLoadedSliderPosition,
    ): Alignment = when (position) {
        ReaderPreferences.SpringLoadedSliderPosition.BOTTOM -> Alignment.BottomCenter
        ReaderPreferences.SpringLoadedSliderPosition.LEFT -> Alignment.BottomStart
        ReaderPreferences.SpringLoadedSliderPosition.RIGHT -> Alignment.BottomEnd
    }

    private fun moveViewerPage(viewer: Viewer?, previous: Boolean) {
        if (previous) {
            when (viewer) {
                is PagerViewer -> viewer.moveToPrevious()
                is WebtoonViewer -> viewer.scrollUp()
            }
        } else {
            when (viewer) {
                is PagerViewer -> viewer.moveToNext()
                is WebtoonViewer -> viewer.scrollDown()
            }
        }
    }

    private fun computeUpdatedDragPercents(
        position: ReaderPreferences.SpringLoadedSliderPosition,
        bounds: SpringLoadedSliderBounds,
        dragSidePercent: Float,
        dragBottomPercent: Float,
        dxDp: Float,
        dyDp: Float,
    ): Pair<Float, Float> {
        val deltaSideDp = when (position) {
            ReaderPreferences.SpringLoadedSliderPosition.RIGHT -> -dxDp
            ReaderPreferences.SpringLoadedSliderPosition.BOTTOM,
            ReaderPreferences.SpringLoadedSliderPosition.LEFT,
            -> dxDp
        }
        val deltaSidePercent = if (bounds.maxSideOffsetDp > 0f) {
            deltaSideDp / bounds.maxSideOffsetDp * 100f
        } else {
            0f
        }
        val deltaBottomPercent = if (bounds.maxBottomOffsetDp > 0f) {
            -dyDp / bounds.maxBottomOffsetDp * 100f
        } else {
            0f
        }
        return (dragSidePercent + deltaSidePercent).coerceIn(0f, 100f) to
            (dragBottomPercent + deltaBottomPercent).coerceIn(0f, 100f)
    }

    @Composable
    private fun DragPositionHalfScreenGuide(
        position: ReaderPreferences.SpringLoadedSliderPosition,
    ) {
        if (position == ReaderPreferences.SpringLoadedSliderPosition.BOTTOM) return
        val guideHintRes = if (position == ReaderPreferences.SpringLoadedSliderPosition.LEFT) {
            KMR.strings.pref_spring_loaded_slider_drag_hint_left
        } else {
            KMR.strings.pref_spring_loaded_slider_drag_hint_right
        }
        SpringLoadedSliderHalfScreenGuide(
            position = position,
            text = stringResource(guideHintRes),
        )
    }

    @Composable
    private fun SpringLoadedSliderViewport(
        state: ReaderViewModel.State,
        overlayState: SpringLoadedSliderOverlayState,
        activeSliderPosition: ReaderPreferences.SpringLoadedSliderPosition,
        displayedBottomPercent: Int,
        displayedSidePercent: Int,
        leftOffsetX: Int,
        rightOffsetX: Int,
        buttonSpacing: Int,
        sliderSize: ReaderPreferences.SpringLoadedSliderSize,
        sliderOpacity: Int,
        activePreviewState: SliderPreviewState,
        isBottomHintHighlighted: Boolean,
        safeInsets: ReaderSafeInsets,
    ) {
        val isDragging = overlayState.isDraggingSliderPosition
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = safeInsets.leftSafeInsetDp.dp,
                        end = safeInsets.rightSafeInsetDp.dp,
                        bottom = safeInsets.navBottomDp.dp,
                    ),
            ) {
                SpringLoadedPageSlider(
                    onPreviousPage = { moveViewerPage(state.viewer, previous = true) },
                    onNextPage = { moveViewerPage(state.viewer, previous = false) },
                    position = activeSliderPosition,
                    bottomOffsetPercent = displayedBottomPercent,
                    sideOffsetPercent = displayedSidePercent,
                    leftOffsetXDp = leftOffsetX,
                    rightOffsetXDp = rightOffsetX,
                    buttonSpacingDp = buttonSpacing,
                    buttonSizeDp = sliderSize.buttonSizeDp,
                    iconSizeDp = sliderSize.iconSizeDp,
                    opacityPercent = sliderOpacity,
                    previewState = activePreviewState,
                    highlighted = isDragging || isBottomHintHighlighted,
                    interactive = !isDragging,
                    inverted = overlayState.isSliderInverted,
                    containerWidthDp = safeInsets.containerWidthDp,
                    containerHeightDp = safeInsets.containerHeightDp,
                    topSafeInsetDp = safeInsets.topSafeInsetDp,
                    bottomSafeInsetDp = safeInsets.navBottomDp,
                    leftSafeInsetDp = safeInsets.leftSafeInsetDp,
                    rightSafeInsetDp = safeInsets.rightSafeInsetDp,
                    modifier = Modifier.align(sliderAlignmentFor(activeSliderPosition)),
                )
            }
        }
    }

    @Composable
    private fun ReaderActivity.SpringLoadedSliderKeyedContent(
        state: ReaderViewModel.State,
        overlayState: SpringLoadedSliderOverlayState,
        activeSliderPosition: ReaderPreferences.SpringLoadedSliderPosition,
        activePresetIndex: Int,
        activePreviewState: SliderPreviewState,
        sliderSize: ReaderPreferences.SpringLoadedSliderSize,
        sliderOpacity: Int,
        isLandscape: Boolean,
        safeInsets: ReaderSafeInsets,
    ) {
        val isDragging = overlayState.isDraggingSliderPosition
        val sliderPrefs = remember(activeSliderPosition, isLandscape, activePresetIndex) {
            readerPreferences.springLoadedSliderPrefs(
                activeSliderPosition,
                isLandscape,
                activePresetIndex,
            )
        }
        val springLoadedSliderBottomOffset by sliderPrefs.bottomOffset.collectAsState()
        val springLoadedSliderSideOffset by sliderPrefs.sideOffset.collectAsState()
        val leftOffsetX by sliderPrefs.leftOffsetX.collectAsState()
        val rightOffsetX by sliderPrefs.rightOffsetX.collectAsState()
        val buttonSpacing by sliderPrefs.buttonSpacing.collectAsState()

        val sliderBounds = computeSpringLoadedSliderBounds(
            position = activeSliderPosition,
            buttonSpacingDp = buttonSpacing,
            buttonSizeDp = sliderSize.buttonSizeDp,
            iconSizeDp = sliderSize.iconSizeDp,
            containerWidthDp = safeInsets.containerWidthDp,
            containerHeightDp = safeInsets.containerHeightDp,
            topSafeInsetDp = safeInsets.topSafeInsetDp,
            bottomSafeInsetDp = safeInsets.navBottomDp,
            leftSafeInsetDp = safeInsets.leftSafeInsetDp,
            rightSafeInsetDp = safeInsets.rightSafeInsetDp,
        )
        val currentSliderBounds by rememberUpdatedState(sliderBounds)

        var dragBottomPercent by remember {
            mutableFloatStateOf(springLoadedSliderBottomOffset.coerceIn(0, 100).toFloat())
        }
        var dragSidePercent by remember {
            mutableFloatStateOf(springLoadedSliderSideOffset.coerceIn(0, 100).toFloat())
        }
        var hasDragged by remember { mutableStateOf(false) }

        fun commitDragOffsets() {
            if (!hasDragged) return
            val finalBottom = dragBottomPercent.roundToInt().coerceIn(0, 100)
            val finalSide = dragSidePercent.roundToInt().coerceIn(0, 100)
            hasDragged = false
            readerPreferences.setSpringLoadedSliderParam(
                activeSliderPosition,
                isLandscape,
                activePresetIndex,
            ) {
                bottomOffset.set(finalBottom)
                sideOffset.set(finalSide)
            }
        }

        if (isDragging) {
            DisposableEffect(Unit) {
                overlayState.activeDragCommit = ::commitDragOffsets
                onDispose { overlayState.activeDragCommit = null }
            }
            DragPositionHalfScreenGuide(position = activeSliderPosition)
        }

        val displayedBottomPercent = if (isDragging) {
            dragBottomPercent.roundToInt().coerceIn(0, 100)
        } else {
            springLoadedSliderBottomOffset.coerceIn(0, 100)
        }
        val displayedSidePercent = if (isDragging) {
            dragSidePercent.roundToInt().coerceIn(0, 100)
        } else {
            springLoadedSliderSideOffset.coerceIn(0, 100)
        }
        val isBottomHintHighlighted = !isDragging &&
            overlayState.activeSliderModeHint == ReaderPreferences.SpringLoadedSliderPosition.BOTTOM &&
            activeSliderPosition == ReaderPreferences.SpringLoadedSliderPosition.BOTTOM

        SpringLoadedSliderViewport(
            state = state,
            overlayState = overlayState,
            activeSliderPosition = activeSliderPosition,
            displayedBottomPercent = displayedBottomPercent,
            displayedSidePercent = displayedSidePercent,
            leftOffsetX = leftOffsetX,
            rightOffsetX = rightOffsetX,
            buttonSpacing = buttonSpacing,
            sliderSize = sliderSize,
            sliderOpacity = sliderOpacity,
            activePreviewState = activePreviewState,
            isBottomHintHighlighted = isBottomHintHighlighted,
            safeInsets = safeInsets,
        )

        if (isDragging) {
            SpringLoadedSliderDragOverlay(
                position = activeSliderPosition,
                doneText = stringResource(KMR.strings.pref_spring_loaded_slider_drag_done),
                bottomHintText = stringResource(KMR.strings.pref_spring_loaded_slider_drag_hint_bottom),
                onDragDeltaDp = { dxDp, dyDp ->
                    hasDragged = true
                    val (nextSide, nextBottom) = computeUpdatedDragPercents(
                        position = activeSliderPosition,
                        bounds = currentSliderBounds,
                        dragSidePercent = dragSidePercent,
                        dragBottomPercent = dragBottomPercent,
                        dxDp = dxDp,
                        dyDp = dyDp,
                    )
                    dragSidePercent = nextSide
                    dragBottomPercent = nextBottom
                },
                onDragFinished = ::commitDragOffsets,
                onDone = { exitDragSliderPosition(overlayState) },
            )
        }
    }

    @Composable
    private fun ReaderActivity.SpringLoadedSliderActiveOverlay(
        state: ReaderViewModel.State,
        overlayState: SpringLoadedSliderOverlayState,
        isWebtoonMode: Boolean,
        isLandscape: Boolean,
        safeInsets: ReaderSafeInsets,
    ) {
        val springLoadedSliderPosition by readerPreferences.springLoadedSliderPosition.collectAsState()
        val activeSliderPosition = (
            overlayState.draggingSliderPosition
                ?: overlayState.sliderPreview.positionOrNull
                ?: springLoadedSliderPosition
            ).effectiveFor(isWebtoonMode)
        val activePresetIndex by remember(activeSliderPosition) {
            readerPreferences.springLoadedSliderActivePreset(activeSliderPosition)
        }.collectAsState()
        val activePreviewState = if (overlayState.isDraggingSliderPosition) {
            SliderPreviewState.Normal
        } else {
            overlayState.sliderPreview.state
        }
        val springLoadedSliderSize by readerPreferences.springLoadedSliderSize.collectAsState()
        val springLoadedSliderOpacity by readerPreferences.springLoadedSliderOpacity.collectAsState()

        key(activeSliderPosition, isLandscape, overlayState.isDraggingSliderPosition, activePresetIndex) {
            SpringLoadedSliderKeyedContent(
                state = state,
                overlayState = overlayState,
                activeSliderPosition = activeSliderPosition,
                activePresetIndex = activePresetIndex,
                activePreviewState = activePreviewState,
                sliderSize = springLoadedSliderSize,
                sliderOpacity = springLoadedSliderOpacity,
                isLandscape = isLandscape,
                safeInsets = safeInsets,
            )
        }
    }

    @Composable
    private fun ReaderActivity.SpringLoadedSliderOverlay(
        state: ReaderViewModel.State,
        overlayState: SpringLoadedSliderOverlayState,
        isWebtoonMode: Boolean,
        safeInsets: ReaderSafeInsets,
    ) {
        val springLoadedSlider by readerPreferences.springLoadedSlider.collectAsState()
        val isSettingsDialogOpen = state.dialog is ReaderViewModel.Dialog.Settings
        val showSpringLoadedSlider = overlayState.isAdjustingSlider ||
            overlayState.isDraggingSliderPosition ||
            (springLoadedSlider && !state.menuVisible && !isSettingsDialogOpen)
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

        if (showSpringLoadedSlider) {
            SpringLoadedSliderActiveOverlay(
                state = state,
                overlayState = overlayState,
                isWebtoonMode = isWebtoonMode,
                isLandscape = isLandscape,
                safeInsets = safeInsets,
            )
        }

        AnimatedVisibility(
            visible = overlayState.activeSliderModeHint != null &&
                overlayState.activeSliderModeHint != ReaderPreferences.SpringLoadedSliderPosition.BOTTOM &&
                !overlayState.isDraggingSliderPosition,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(400)),
        ) {
            SpringLoadedSliderHalfScreenGuide(
                position = overlayState.lastVerticalModeHint,
                text = stringResource(overlayState.lastVerticalModeHint.titleRes),
            )
        }
    }
    // KMK <--

    @Composable
    private fun ReaderLoadingDialog() {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            text = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        // KMK -->
                        color = MaterialTheme.colorScheme.primary,
                        // KMK <--
                    )
                    Text(stringResource(MR.strings.loading))
                }
            },
        )
    }

    @Composable
    private fun ReaderActivity.ReaderReadingModeSelectDialog(
        settingsScreenModel: ReaderSettingsScreenModel,
        onDismissRequest: () -> Unit,
    ) {
        ReadingModeSelectDialog(
            onDismissRequest = onDismissRequest,
            screenModel = settingsScreenModel,
            onChange = { stringRes ->
                menuToggleToast?.cancel()
                if (!readerPreferences.showReadingMode.get()) {
                    menuToggleToast = toast(stringRes)
                }
            },
        )
    }

    @Composable
    private fun ReaderActivity.ReaderPageActionsDialogHost(
        dialog: ReaderViewModel.Dialog.PageActions,
        externalStoragePermissionNotGranted: Boolean,
        onRequestStoragePermission: () -> Unit,
        onDismissRequest: () -> Unit,
    ) {
        ReaderPageActionsDialog(
            onDismissRequest = onDismissRequest,
            onSetAsCover = viewModel::setAsCover,
            onShare = viewModel::shareImage,
            // SY -->
            onSave = { extra ->
                // KMK -->
                if (externalStoragePermissionNotGranted) {
                    onRequestStoragePermission()
                } else {
                    // KMK <--
                    viewModel.saveImage(extra)
                }
            },
            onShareCombined = viewModel::shareImages,
            onSaveCombined = {
                // KMK -->
                if (externalStoragePermissionNotGranted) {
                    onRequestStoragePermission()
                } else {
                    // KMK <--
                    viewModel.saveImages()
                }
            },
            hasExtraPage = dialog.extraPage != null,
        )
    }

    @Composable
    private fun ReaderActivity.ReaderChapterListDialog(
        settingsScreenModel: ReaderSettingsScreenModel,
        dateRelativeTime: Boolean,
        onDismissRequest: () -> Unit,
    ) {
        var chapters by remember {
            mutableStateOf(viewModel.getChapters().toImmutableList())
        }
        ChapterListDialog(
            onDismissRequest = onDismissRequest,
            screenModel = settingsScreenModel,
            chapters = chapters,
            onClickChapter = {
                viewModel.loadNewChapterFromDialog(it)
                onDismissRequest()
            },
            onBookmark = { chapter ->
                viewModel.toggleBookmark(chapter.id, !chapter.bookmark)
                chapters = chapters.map {
                    if (it.chapter.id == chapter.id) {
                        it.copy(chapter = chapter.copy(bookmark = !chapter.bookmark))
                    } else {
                        it
                    }
                }.toImmutableList()
            },
            dateRelativeTime,
            // KMK -->
            onDownloadAction = { chapter, action ->
                viewModel.handleDownloadAction(chapter, action)
            },
            // KMK <--
        )
    }

    // SY -->
    @Composable
    private fun ReaderSyHelpDialog(
        dialog: ReaderViewModel.Dialog,
        onDismissRequest: () -> Unit,
    ) {
        val (titleRes, textRes) = when (dialog) {
            ReaderViewModel.Dialog.AutoScrollHelp ->
                SYMR.strings.eh_autoscroll_help to SYMR.strings.eh_autoscroll_help_message
            ReaderViewModel.Dialog.BoostPageHelp ->
                SYMR.strings.eh_boost_page_help to SYMR.strings.eh_boost_page_help_message
            ReaderViewModel.Dialog.RetryAllHelp ->
                SYMR.strings.eh_retry_all_help to SYMR.strings.eh_retry_all_help_message
            else -> return
        }
        AlertDialog(
            onDismissRequest = onDismissRequest,
            confirmButton = {
                TextButton(onClick = onDismissRequest) {
                    Text(text = stringResource(MR.strings.action_ok))
                }
            },
            title = { Text(text = stringResource(titleRes)) },
            text = { Text(text = stringResource(textRes)) },
        )
    }
    // SY <--

    @Composable
    private fun ReaderActivity.ReaderDialogs(
        state: ReaderViewModel.State,
        settingsScreenModel: ReaderSettingsScreenModel,
        // KMK -->
        sliderOverlayState: SpringLoadedSliderOverlayState,
        isWebtoonMode: Boolean,
        // KMK <--
    ) {
        // KMK -->
        val context = LocalContext.current
        val externalStoragePermissionNotGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_DENIED
        val permissionRequester = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
            onResult = {
                toast(KMR.strings.permission_writing_external_storage_succeed)
            },
        )
        // KMK <--

        val onDismissRequest = viewModel::closeDialog
        when (val dialog = state.dialog) {
            is ReaderViewModel.Dialog.Loading -> ReaderLoadingDialog()

            is ReaderViewModel.Dialog.Settings -> {
                ReaderSettingsDialog(
                    onDismissRequest = {
                        // KMK -->
                        sliderOverlayState.sliderPreview = SpringLoadedSliderPreview.None
                        sliderOverlayState.restoreSliderPosition = null
                        // KMK <--
                        onDismissRequest()
                    },
                    onShowMenus = { setMenuVisibility(true) },
                    onHideMenus = { setMenuVisibility(false) },
                    screenModel = settingsScreenModel,
                    // KMK -->
                    onPreviewChanged = { sliderOverlayState.sliderPreview = it },
                    initialSliderPosition = sliderOverlayState.restoreSliderPosition,
                    onInitialSliderPositionConsumed = { sliderOverlayState.restoreSliderPosition = null },
                    onStartDragPosition = { position ->
                        sliderOverlayState.sliderPreview = SpringLoadedSliderPreview.None
                        sliderOverlayState.pendingSliderModeHint = null
                        sliderOverlayState.activeSliderModeHint = null
                        sliderOverlayState.draggingSliderPosition = position.effectiveFor(isWebtoonMode)
                        onDismissRequest()
                        setMenuVisibility(false)
                    },
                    // KMK <--
                )
            }

            is ReaderViewModel.Dialog.ReadingModeSelect -> {
                ReaderReadingModeSelectDialog(
                    settingsScreenModel = settingsScreenModel,
                    onDismissRequest = onDismissRequest,
                )
            }

            is ReaderViewModel.Dialog.OrientationModeSelect -> {
                OrientationSelectDialog(
                    onDismissRequest = onDismissRequest,
                    screenModel = settingsScreenModel,
                    onChange = { stringRes ->
                        menuToggleToast?.cancel()
                        menuToggleToast = toast(stringRes)
                    },
                )
            }

            is ReaderViewModel.Dialog.PageActions -> {
                ReaderPageActionsDialogHost(
                    dialog = dialog,
                    externalStoragePermissionNotGranted = externalStoragePermissionNotGranted,
                    onRequestStoragePermission = {
                        permissionRequester.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    },
                    onDismissRequest = onDismissRequest,
                )
            }

            is ReaderViewModel.Dialog.ChapterList -> {
                ReaderChapterListDialog(
                    settingsScreenModel = settingsScreenModel,
                    dateRelativeTime = state.dateRelativeTime,
                    onDismissRequest = onDismissRequest,
                )
            }

            // SY -->
            ReaderViewModel.Dialog.AutoScrollHelp,
            ReaderViewModel.Dialog.BoostPageHelp,
            ReaderViewModel.Dialog.RetryAllHelp,
            -> ReaderSyHelpDialog(
                dialog = dialog,
                onDismissRequest = onDismissRequest,
            )
            // SY <--

            null -> {}
        }
    }

    /**
     * Called when the activity is destroyed. Cleans up the viewer, configuration and any view.
     */
    override fun onDestroy() {
        super.onDestroy()
        viewModel.state.value.viewer?.destroy()
        config = null
        menuToggleToast?.cancel()
        readingModeToast?.cancel()
    }

    override fun onPause() {
        lifecycleScope.launchNonCancellable {
            viewModel.updateHistory()
        }

        // AM (DISCORD) -->
        // KMK -->
        isShown = false
        // KMK <--
        updateDiscordRPC(exitingReader = true)
        // <-- AM (DISCORD)

        super.onPause()
    }

    /**
     * Set menu visibility again on activity resume to apply immersive mode again if needed.
     * Helps with rotations.
     */
    override fun onResume() {
        super.onResume()
        viewModel.restartReadTimer()

        // AM (DISCORD) -->
        // KMK -->
        isShown = true
        // KMK <--
        updateDiscordRPC(exitingReader = false)
        // <-- AM (DISCORD)

        setMenuVisibility(viewModel.state.value.menuVisible)
    }

    /**
     * Called when the window focus changes. It sets the menu visibility to the last known state
     * to apply immersive mode again if needed.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            setMenuVisibility(viewModel.state.value.menuVisible)
        }
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        assistUrl?.let { outContent.webUri = it.toUri() }
    }

    /**
     * Called when the user clicks the back key or the button on the toolbar. The call is
     * delegated to the presenter.
     */
    override fun finish() {
        viewModel.onActivityFinish()
        super.finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                R.anim.shared_axis_x_pop_enter,
                R.anim.shared_axis_x_pop_exit,
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.shared_axis_x_pop_enter, R.anim.shared_axis_x_pop_exit)
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_N) {
            loadNextChapter()
            return true
        } else if (keyCode == KeyEvent.KEYCODE_P) {
            loadPreviousChapter()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    /**
     * Dispatches a key event. If the viewer doesn't handle it, call the default implementation.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handled = viewModel.state.value.viewer?.handleKeyEvent(event) ?: false
        return handled || super.dispatchKeyEvent(event)
    }

    /**
     * Dispatches a generic motion event. If the viewer doesn't handle it, call the default
     * implementation.
     */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val handled = viewModel.state.value.viewer?.handleGenericMotionEvent(event) ?: false
        return handled || super.dispatchGenericMotionEvent(event)
    }

    @Composable
    private fun ContentOverlay(state: ReaderViewModel.State) {
        val flashOnPageChange by readerPreferences.flashOnPageChange.collectAsState()

        val colorOverlayEnabled by readerPreferences.colorFilter.collectAsState()
        val colorOverlay by readerPreferences.colorFilterValue.collectAsState()
        val colorOverlayMode by readerPreferences.colorFilterMode.collectAsState()
        val colorOverlayBlendMode = remember(colorOverlayMode) {
            ReaderPreferences.ColorFilterMode.getOrNull(colorOverlayMode)?.second
        }

        ReaderContentOverlay(
            brightness = state.brightnessOverlayValue,
            color = colorOverlay.takeIf { colorOverlayEnabled },
            colorBlendMode = colorOverlayBlendMode,
        )

        if (flashOnPageChange) {
            DisplayRefreshHost(hostState = displayRefreshHost)
        }
    }

    @Composable
    fun AppBars(
        state: ReaderViewModel.State,
        // KMK -->
        forceHide: Boolean = false,
        // KMK <--
    ) {
        if (!ifSourcesLoaded()) {
            return
        }

        val isHttpSource = viewModel.getSource() is HttpSource

        val cropBorderPaged by readerPreferences.cropBorders.collectAsState()
        val cropBorderWebtoon by readerPreferences.cropBordersWebtoon.collectAsState()
        // SY -->
        val readingMode = viewModel.getMangaReadingMode()
        val isPagerType = ReadingMode.isPagerType(readingMode)
        val isWebtoon = ReadingMode.WEBTOON.flagValue == readingMode
        val cropBorderContinuousVertical by readerPreferences.cropBordersContinuousVertical.collectAsState()
        val cropEnabled = if (isPagerType) {
            cropBorderPaged
        } else if (isWebtoon) {
            cropBorderWebtoon
        } else {
            cropBorderContinuousVertical
        }
        val readerBottomButtons by readerPreferences.readerBottomButtons.changes().map { it.toImmutableSet() }
            .collectAsState(persistentSetOf())
        val dualPageSplitPaged by readerPreferences.dualPageSplitPaged.collectAsState()

        val forceHorizontalSeekbar by readerPreferences.forceHorizontalSeekbar.collectAsState()
        val landscapeVerticalSeekbar by readerPreferences.landscapeVerticalSeekbar.collectAsState()
        val leftHandedVerticalSeekbar by readerPreferences.leftVerticalSeekbar.collectAsState()
        val configuration = LocalConfiguration.current
        val verticalSeekbarLandscape =
            configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && landscapeVerticalSeekbar
        val verticalSeekbarHorizontal = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val viewerIsVertical = (state.viewer is WebtoonViewer || state.viewer is VerticalPagerViewer)
        val showVerticalSeekbar =
            !forceHorizontalSeekbar && (verticalSeekbarLandscape || verticalSeekbarHorizontal) && viewerIsVertical
        val navBarType = when {
            !showVerticalSeekbar -> NavBarType.Bottom
            leftHandedVerticalSeekbar -> NavBarType.VerticalLeft
            else -> NavBarType.VerticalRight
        }
        // SY <--

        ReaderAppBars(
            visible = state.menuVisible/* KMK --> */ && !forceHide/* KMK <-- */,

            mangaTitle = state.manga?.title,
            chapterTitle = state.currentChapter?.chapter?.name,
            navigateUp = onBackPressedDispatcher::onBackPressed,
            onClickTopAppBar = ::openMangaScreen,
            bookmarked = state.bookmarked,
            onToggleBookmarked = viewModel::toggleChapterBookmark,
            onOpenInWebView = ::openChapterInWebView.takeIf { isHttpSource },
            onOpenInBrowser = ::openChapterInBrowser.takeIf { isHttpSource },
            onShare = ::shareChapter.takeIf { isHttpSource },

            viewer = state.viewer,
            onNextChapter = ::loadNextChapter,
            enabledNext = state.viewerChapters?.nextChapter != null,
            onPreviousChapter = ::loadPreviousChapter,
            enabledPrevious = state.viewerChapters?.prevChapter != null,
            currentPage = state.currentPage,
            totalPages = state.totalPages,
            onPageIndexChange = {
                isScrollingThroughPages = true
                moveToPageIndex(it)
            },

            readingMode = ReadingMode.fromPreference(
                viewModel.getMangaReadingMode(resolveDefault = false),
            ),
            onClickReadingMode = viewModel::openReadingModeSelectDialog,
            orientation = ReaderOrientation.fromPreference(
                viewModel.getMangaOrientation(resolveDefault = false),
            ),
            onClickOrientation = viewModel::openOrientationModeSelectDialog,
            cropEnabled = cropEnabled,
            onClickCropBorder = {
                val enabled = viewModel.toggleCropBorders()
                menuToggleToast?.cancel()
                menuToggleToast = toast(if (enabled) MR.strings.on else MR.strings.off)
            },
            onClickSettings = viewModel::openSettingsDialog,
            // SY -->
            isExhToolsVisible = state.ehUtilsVisible,
            onSetExhUtilsVisibility = viewModel::showEhUtils,
            isAutoScroll = state.autoScroll,
            isAutoScrollEnabled = state.isAutoScrollEnabled,
            onToggleAutoscroll = viewModel::toggleAutoScroll,
            autoScrollFrequency = state.ehAutoscrollFreq,
            onSetAutoScrollFrequency = viewModel::setAutoScrollFrequency,
            onClickAutoScrollHelp = viewModel::openAutoScrollHelpDialog,
            onClickRetryAll = ::exhRetryAll,
            onClickRetryAllHelp = viewModel::openRetryAllHelp,
            onClickBoostPage = ::exhBoostPage,
            onClickBoostPageHelp = viewModel::openBoostPageHelp,
            currentPageText = state.currentPageText,
            navBarType = navBarType,
            enabledButtons = readerBottomButtons,
            currentReadingMode = ReadingMode.fromPreference(
                viewModel.getMangaReadingMode(resolveDefault = true),
            ),
            dualPageSplitEnabled = dualPageSplitPaged,
            doublePages = state.doublePages,
            onClickChapterList = viewModel::openChapterListDialog,
            onClickPageLayout = {
                if (readerPreferences.pageLayout.get() == PagerConfig.PageLayout.AUTOMATIC) {
                    (viewModel.state.value.viewer as? PagerViewer)?.config?.let { config ->
                        config.doublePages = !config.doublePages
                        reloadChapters(config.doublePages, true)
                    }
                } else {
                    readerPreferences.pageLayout.set(1 - readerPreferences.pageLayout.get())
                }
            },
            onClickShiftPage = ::shiftDoublePages,
            // SY <--
        )
    }

    // KMK -->
    @Composable
    private fun seedColorState(): ComposeColor? {
        val state by viewModel.state.collectAsState()
        return state.manga?.asMangaCover()?.vibrantCoverColor?.let { ComposeColor(it) }
            ?: seedColorStatic()
    }

    private fun seedColorStatic(): ComposeColor? {
        return viewModel.manga?.asMangaCover()?.vibrantCoverColor?.let { ComposeColor(it) }
            ?: intent.extras?.getLong("manga")?.takeIf { it > 0 }
                ?.let { MangaCover.vibrantCoverColorMap[it] }
                ?.let { ComposeColor(it) }
    }
    // KMK <--

    // EXH -->
    private fun enableExhAutoScroll() {
        readerPreferences.autoscrollInterval.changes()
            .combine(viewModel.state.map { it.autoScroll }.distinctUntilChanged()) { interval, enabled ->
                interval.toDouble() to enabled
            }.mapLatest { (intervalFloat, enabled) ->
                if (enabled) {
                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                        val interval = intervalFloat.seconds
                        while (true) {
                            if (!viewModel.state.value.menuVisible) {
                                viewModel.state.value.viewer.let { v ->
                                    when (v) {
                                        is PagerViewer -> v.moveToNext()
                                        is WebtoonViewer -> {
                                            if (readerPreferences.smoothAutoScroll.get()) {
                                                v.linearScroll(interval)
                                            } else {
                                                v.scrollDown()
                                            }
                                        }
                                    }
                                }
                                delay(interval)
                            } else {
                                delay(100)
                            }
                        }
                    }
                }
            }
            .launchIn(lifecycleScope)
    }

    private fun exhRetryAll() {
        var retried = 0

        viewModel.state.value.viewerChapters
            ?.currChapter
            ?.pages
            ?.forEachIndexed { _, page ->
                var shouldQueuePage = false
                if (page.status is Page.State.Error) {
                    shouldQueuePage = true
                } /*else if (page.status == Page.State.LoadPage ||
                                    page.status == Page.State.DownloadImage) {
                                // Do nothing
                            }*/

                if (shouldQueuePage) {
                    // KMK -->
                    // HttpPageLoader.retryPage marks the page as loading itself, so only the boosted current page
                    // needs Queue. Setting it before retryPage would let a queue worker take a leftover entry for the
                    // page in between and download it once more before the retry does.
                    if (page.chapter.pageLoader !is HttpPageLoader || page.index == exhCurrentpage()?.index) {
                        // KMK <--
                        page.status = Page.State.Queue
                        // KMK -->
                    }
                    // KMK <--
                } else {
                    return@forEachIndexed
                }

                // If we are using EHentai/ExHentai, get a new image URL
                viewModel.manga?.let { m ->
                    val src = sourceManager.get(m.source)
                    if (src?.isEhBasedSource() == true) {
                        page.imageUrl = null
                    }
                }

                val loader = page.chapter.pageLoader
                if (page.index == exhCurrentpage()?.index && loader is HttpPageLoader) {
                    loader.boostPage(page)
                } else {
                    loader?.retryPage(page)
                }

                retried++
            }

        toast(pluralStringResource(SYMR.plurals.eh_retry_toast, retried, retried))
    }

    private fun exhBoostPage() {
        viewModel.state.value.viewer ?: return
        val curPage = exhCurrentpage() ?: run {
            toast(SYMR.strings.eh_boost_page_invalid)
            return
        }

        if (curPage.status is Page.State.Error) {
            toast(SYMR.strings.eh_boost_page_errored)
        } else if (curPage.status == Page.State.LoadPage || curPage.status == Page.State.DownloadImage) {
            toast(SYMR.strings.eh_boost_page_downloading)
        } else if (curPage.status == Page.State.Ready) {
            toast(SYMR.strings.eh_boost_page_downloaded)
        } else {
            val loader = (viewModel.state.value.viewerChapters?.currChapter?.pageLoader as? HttpPageLoader)
            if (loader != null) {
                loader.boostPage(curPage)
                toast(SYMR.strings.eh_boost_boosted)
            } else {
                toast(SYMR.strings.eh_boost_invalid_loader)
            }
        }
    }

    private fun exhCurrentpage(): ReaderPage? {
        val viewer = viewModel.state.value.viewer
        val currentPage = (((viewer as? PagerViewer)?.currentPage ?: (viewer as? WebtoonViewer)?.currentPage) as? ReaderPage)?.index
        return currentPage?.let { viewModel.state.value.viewerChapters?.currChapter?.pages?.getOrNull(it) }
    }

    fun reloadChapters(doublePages: Boolean, force: Boolean = false) {
        val viewer = viewModel.state.value.viewer as? PagerViewer ?: return
        viewer.updateShifting()
        if (!force && viewer.config.autoDoublePages) {
            setDoublePageMode(viewer)
        } else {
            viewer.config.doublePages = doublePages
            viewModel.setDoublePages(viewer.config.doublePages)
        }
        val currentChapter = viewModel.state.value.currentChapter
        if (doublePages) {
            // If we're moving from singe to double, we want the current page to be the first page
            val currentPage = viewModel.state.value.currentPage
            viewer.config.shiftDoublePage = (
                currentPage + (currentChapter?.pages?.take(currentPage)?.count { it.fullPage || it.isolatedPage } ?: 0)
                ) % 2 != 0
        }
        viewModel.state.value.viewerChapters?.let {
            viewer.setChaptersInternal(it)
        }
    }

    private fun setDoublePageMode(viewer: PagerViewer) {
        val currentOrientation = resources.configuration.orientation
        // A paired holder renders only its first page in split mode, dropping the sibling.
        viewer.config.doublePages = currentOrientation == Configuration.ORIENTATION_LANDSCAPE &&
            !viewer.config.dualPageSplit
        viewModel.setDoublePages(viewer.config.doublePages)
    }

    private fun shiftDoublePages() {
        val viewer = viewModel.state.value.viewer as? PagerViewer ?: return
        viewer.config.let { config ->
            config.shiftDoublePage = !config.shiftDoublePage
            viewModel.state.value.viewerChapters?.let {
                viewer.updateShifting()
                viewer.setChaptersInternal(it)
                invalidateOptionsMenu()
            }
        }
    }
    // EXH <--

    /**
     * Sets the visibility of the menu according to [visible].
     */
    private fun setMenuVisibility(visible: Boolean) {
        viewModel.showMenus(visible)
        if (visible) {
            windowInsetsController.show(WindowInsetsCompat.Type.systemBars())
        } else if (readerPreferences.fullscreen.get()) {
            windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /**
     * Called from the presenter when a manga is ready. Used to instantiate the appropriate viewer.
     */
    private fun updateViewer() {
        val prevViewer = viewModel.state.value.viewer
        val newViewer = ReadingMode.toViewer(
            viewModel.getMangaReadingMode(),
            this,
            // KMK -->
            seedColor = seedColorStatic()?.toArgb(),
            // KMK <--
        )

        if (window.sharedElementEnterTransition is MaterialContainerTransform) {
            // Wait until transition is complete to avoid crash on API 26
            window.sharedElementEnterTransition.doOnEnd {
                setOrientation(viewModel.getMangaOrientation())
            }
        } else {
            setOrientation(viewModel.getMangaOrientation())
        }

        // Destroy previous viewer if there was one
        if (prevViewer != null) {
            prevViewer.destroy()
            binding.viewerContainer.removeAllViews()
        }
        viewModel.onViewerLoaded(newViewer)
        updateViewerInset(readerPreferences.fullscreen.get(), readerPreferences.drawUnderCutout.get())
        binding.viewerContainer.addView(newViewer.getView())

        // SY -->
        if (newViewer is PagerViewer) {
            if (readerPreferences.pageLayout.get() == PagerConfig.PageLayout.AUTOMATIC) {
                setDoublePageMode(newViewer)
            }
            viewModel.state.value.lastShiftDoubleState?.let { newViewer.config.shiftDoublePage = it }
        }

        val manga = viewModel.state.value.manga
        val defaultReaderType = manga?.defaultReaderType(
            manga.mangaType(sourceName = sourceManager.get(manga.source)?.name),
        )
        if (
            readerPreferences.useAutoWebtoon.get() &&
            (manga?.readingMode?.toInt() ?: ReadingMode.DEFAULT.flagValue) == ReadingMode.DEFAULT.flagValue &&
            defaultReaderType != null &&
            defaultReaderType == ReadingMode.WEBTOON.flagValue
        ) {
            readingModeToast?.cancel()
            readingModeToast = toast(SYMR.strings.eh_auto_webtoon_snack)
        } else if (readerPreferences.showReadingMode.get()) {
            // SY <--
            showReadingModeToast(viewModel.getMangaReadingMode())
        }

        loadingIndicator = ReaderProgressIndicator(
            context = this,
            // KMK -->
            seedColor = seedColorStatic()?.toArgb(),
            // KMK <--
        )
        binding.readerContainer.addView(loadingIndicator)

        startPostponedEnterTransition()
    }

    private fun openMangaScreen() {
        viewModel.manga?.id?.let { id ->
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    action = Constants.SHORTCUT_MANGA
                    putExtra(Constants.MANGA_EXTRA, id)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                },
            )
        }
    }

    private fun openChapterInWebView() {
        val manga = viewModel.manga ?: return
        val source = viewModel.getSource() ?: return
        assistUrl?.let {
            val intent = WebViewActivity.newIntent(this@ReaderActivity, it, source.id, manga.title)
            startActivity(intent)
        }
    }

    private fun openChapterInBrowser() {
        assistUrl?.let {
            openInBrowser(it.toUri(), forceDefaultBrowser = false)
        }
    }

    private fun shareChapter() {
        assistUrl?.let {
            val intent = it.toUri().toShareIntent(this, type = "text/plain")
            startActivity(intent)
        }
    }

    private fun showReadingModeToast(mode: Int) {
        try {
            readingModeToast?.cancel()
            readingModeToast = toast(ReadingMode.fromPreference(mode).stringRes)
        } catch (_: ArrayIndexOutOfBoundsException) {
            logcat(LogPriority.ERROR) { "Unknown reading mode: $mode" }
        }
    }

    /**
     * Called from the presenter whenever a new [viewerChapters] have been set. It delegates the
     * method to the current viewer, but also set the subtitle on the toolbar, and
     * hides or disables the reader prev/next buttons if there's a prev or next chapter
     */
    @SuppressLint("RestrictedApi")
    private fun setChapters(viewerChapters: ViewerChapters) {
        binding.readerContainer.removeView(loadingIndicator)
        // SY -->
        val state = viewModel.state.value
        if (state.indexChapterToShift != null && state.indexPageToShift != null) {
            viewerChapters.currChapter.pages?.find {
                it.index == state.indexPageToShift && it.chapter.chapter.id == state.indexChapterToShift
            }?.let {
                (viewModel.state.value.viewer as? PagerViewer)?.updateShifting(it)
            }
            viewModel.setIndexChapterToShift(null)
            viewModel.setIndexPageToShift(null)
        } else if (state.lastShiftDoubleState != null) {
            val currentChapter = viewerChapters.currChapter
            (viewModel.state.value.viewer as? PagerViewer)?.config?.shiftDoublePage = (
                currentChapter.requestedPage +
                    (
                        currentChapter.pages?.take(currentChapter.requestedPage)
                            ?.count { it.fullPage || it.isolatedPage } ?: 0
                        )
                ) % 2 != 0
        }
        // SY <--

        viewModel.state.value.viewer?.setChapters(viewerChapters)

        lifecycleScope.launchIO {
            viewModel.getChapterUrl()?.let { url ->
                assistUrl = url
            }
        }

        // AM (DISCORD) -->
        updateDiscordRPC(exitingReader = false)
        // <-- AM (DISCORD)
    }

    /**
     * Called from the presenter if the initial load couldn't load the pages of the chapter. In
     * this case the activity is closed and a toast is shown to the user.
     */
    private fun setInitialChapterError(error: Throwable) {
        logcat(LogPriority.ERROR, error)
        finish()
        toast(error.message)
    }

    /**
     * Called from the presenter whenever it's loading the next or previous chapter. It shows or
     * dismisses a non-cancellable dialog to prevent user interaction according to the value of
     * [show]. This is only used when the next/previous buttons on the toolbar are clicked; the
     * other cases are handled with chapter transitions on the viewers and chapter preloading.
     */
    private fun setProgressDialog(show: Boolean) {
        if (show) {
            viewModel.showLoadingDialog()
        } else {
            viewModel.closeDialog()
        }
    }

    /**
     * Moves the viewer to the given page [index]. It does nothing if the viewer is null or the
     * page is not found.
     */
    private fun moveToPageIndex(index: Int) {
        val viewer = viewModel.state.value.viewer ?: return
        val currentChapter = viewModel.state.value.currentChapter ?: return
        val page = currentChapter.pages?.getOrNull(index) ?: return
        viewer.moveToPage(page)
    }

    /**
     * Tells the presenter to load the next chapter and mark it as active. The progress dialog
     * should be automatically shown.
     */
    private fun loadNextChapter() {
        lifecycleScope.launch {
            viewModel.loadNextChapter()
            moveToPageIndex(0)
        }
    }

    /**
     * Tells the presenter to load the previous chapter and mark it as active. The progress dialog
     * should be automatically shown.
     */
    private fun loadPreviousChapter() {
        lifecycleScope.launch {
            viewModel.loadPreviousChapter()
            moveToPageIndex(0)
        }
    }

    /**
     * Called from the viewer whenever a [page] is marked as active. It updates the values of the
     * bottom menu and delegates the change to the presenter.
     */
    fun onPageSelected(page: ReaderPage, hasExtraPage: Boolean = false) {
        // SY -->
        val currentPageText = if (hasExtraPage) {
            val invertDoublePage = (viewModel.state.value.viewer as? PagerViewer)?.config?.invertDoublePages ?: false
            if ((resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_LTR) xor
                invertDoublePage
            ) {
                "${page.number}-${page.number + 1}"
            } else {
                "${page.number + 1}-${page.number}"
            }
        } else {
            "${page.number}"
        }
        // SY <--
        viewModel.onPageSelected(page, /* SY --> */ currentPageText, hasExtraPage /* SY <-- */)
    }

    /**
     * Called from the viewer whenever a [page] is long clicked. A bottom sheet with a list of
     * actions to perform is shown.
     */
    fun onPageLongTap(page: ReaderPage, /* SY --> */ extraPage: ReaderPage? = null /* SY <-- */) {
        viewModel.openPageDialog(page, /* SY --> */ extraPage /* SY <-- */)
    }

    /**
     * Called from the viewer when the given [chapter] should be preloaded. It should be called when
     * the viewer is reaching the beginning or end of a chapter or the transition page is active.
     */
    fun requestPreloadChapter(chapter: ReaderChapter) {
        lifecycleScope.launchIO { viewModel.preload(chapter) }
    }

    /**
     * Called from the viewer to toggle the visibility of the menu. It's implemented on the
     * viewer because each one implements its own touch and key events.
     */
    fun toggleMenu() {
        setMenuVisibility(!viewModel.state.value.menuVisible)
    }

    /**
     * Called from the viewer to show the menu.
     */
    fun showMenu() {
        if (!viewModel.state.value.menuVisible) {
            setMenuVisibility(true)
        }
    }

    /**
     * Called from the viewer to hide the menu.
     */
    fun hideMenu() {
        if (viewModel.state.value.menuVisible) {
            setMenuVisibility(false)
        }
    }

    /**
     * Called from the presenter when a page is ready to be shared. It shows Android's default
     * sharing tool.
     */
    fun onShareImageResult(uri: Uri, page: ReaderPage /* SY --> */, secondPage: ReaderPage? = null /* SY <-- */) {
        val manga = viewModel.manga ?: return
        val chapter = page.chapter.chapter

        val intent = uri.toShareIntent(
            context = applicationContext,
            message = // SY -->
            if (secondPage != null) {
                stringResource(
                    SYMR.strings.share_pages_info,
                    manga.title,
                    chapter.name,
                    if (resources.configuration.layoutDirection ==
                        View.LAYOUT_DIRECTION_LTR
                    ) {
                        "${page.number}-${page.number + 1}"
                    } else {
                        "${page.number + 1}-${page.number}"
                    },
                )
            } else {
                // SY <--
                stringResource(MR.strings.share_page_info, manga.title, chapter.name, page.number)
            },
        )
        startActivity(intent)
    }

    private fun onCopyImageResult(uri: Uri) {
        val clipboardManager = applicationContext.getSystemService<ClipboardManager>() ?: return
        val clipData = ClipData.newUri(applicationContext.contentResolver, "", uri)
        clipboardManager.setPrimaryClip(clipData)
    }

    /**
     * Called from the presenter when a page is saved or fails. It shows a message or logs the
     * event depending on the [result].
     */
    private fun onSaveImageResult(result: ReaderViewModel.SaveImageResult) {
        when (result) {
            is ReaderViewModel.SaveImageResult.Success -> {
                toast(MR.strings.picture_saved)
            }
            is ReaderViewModel.SaveImageResult.Error -> {
                logcat(LogPriority.ERROR, result.error)
            }
        }
    }

    /**
     * Called from the presenter when a page is set as cover or fails. It shows a different message
     * depending on the [result].
     */
    private fun onSetAsCoverResult(result: ReaderViewModel.SetAsCoverResult) {
        toast(
            when (result) {
                Success -> MR.strings.cover_updated
                AddToLibraryFirst -> MR.strings.notification_first_add_to_library
                Error -> MR.strings.notification_cover_update_failed
            },
        )
    }

    /**
     * Forces the user preferred [orientation] on the activity.
     */
    private fun setOrientation(orientation: Int) {
        val newOrientation = ReaderOrientation.fromPreference(orientation)
        if (newOrientation.flag != requestedOrientation) {
            requestedOrientation = newOrientation.flag
        }
    }

    /**
     * Updates viewer inset depending on fullscreen reader preferences.
     */
    private fun updateViewerInset(fullscreen: Boolean, drawUnderCutout: Boolean) {
        if (!::binding.isInitialized) return
        val view = binding.viewerContainer

        view.applyInsetsPadding(ViewCompat.getRootWindowInsets(view), fullscreen, drawUnderCutout)
        ViewCompat.setOnApplyWindowInsetsListener(view) { view, windowInsets ->
            view.applyInsetsPadding(windowInsets, fullscreen, drawUnderCutout)
            windowInsets
        }
    }

    private fun View.applyInsetsPadding(
        windowInsets: WindowInsetsCompat?,
        fullscreen: Boolean,
        drawUnderCutout: Boolean,
    ) {
        val insets = when {
            !fullscreen -> windowInsets?.getInsets(WindowInsetsCompat.Type.systemBars())
            !drawUnderCutout -> windowInsets?.getInsets(WindowInsetsCompat.Type.displayCutout())
            else -> null
        }
            ?: Insets.NONE

        setPadding(insets.left, insets.top, insets.right, insets.bottom)
    }

    /**
     * Class that handles the user preferences of the reader.
     */
    private inner class ReaderConfig {

        private fun getCombinedPaint(grayscale: Boolean, invertedColors: Boolean): Paint {
            return Paint().apply {
                colorFilter = ColorMatrixColorFilter(
                    ColorMatrix().apply {
                        if (grayscale) {
                            setSaturation(0f)
                        }
                        if (invertedColors) {
                            postConcat(
                                ColorMatrix(
                                    floatArrayOf(
                                        -1f, 0f, 0f, 0f, 255f,
                                        0f, -1f, 0f, 0f, 255f,
                                        0f, 0f, -1f, 0f, 255f,
                                        0f, 0f, 0f, 1f, 0f,
                                    ),
                                ),
                            )
                        }
                    },
                )
            }
        }

        private val grayBackgroundColor = Color.rgb(0x20, 0x21, 0x25)

        /*
         * Initializes the reader subscriptions.
         */
        init {
            readerPreferences.readerTheme.changes()
                .onEach { theme ->
                    binding.readerContainer.setBackgroundColor(
                        when (theme) {
                            0 -> Color.WHITE
                            2 -> grayBackgroundColor
                            3 -> automaticBackgroundColor()
                            else -> Color.BLACK
                        },
                    )
                }
                .launchIn(lifecycleScope)

            preferences.displayProfile.changes()
                .onEach { setDisplayProfile(it) }
                .launchIn(lifecycleScope)

            readerPreferences.keepScreenOn.changes()
                .onEach(::setKeepScreenOn)
                .launchIn(lifecycleScope)

            readerPreferences.customBrightness.changes()
                .onEach(::setCustomBrightness)
                .launchIn(lifecycleScope)

            combine(
                readerPreferences.grayscale.changes(),
                readerPreferences.invertedColors.changes(),
            ) { grayscale, invertedColors -> grayscale to invertedColors }
                .onEach { (grayscale, invertedColors) ->
                    setLayerPaint(grayscale, invertedColors)
                }
                .launchIn(lifecycleScope)

            combine(
                readerPreferences.fullscreen.changes(),
                readerPreferences.drawUnderCutout.changes(),
            ) { fullscreen, drawUnderCutout -> fullscreen to drawUnderCutout }
                .onEach { (fullscreen, drawUnderCutout) ->
                    updateViewerInset(fullscreen, drawUnderCutout)
                }
                .launchIn(lifecycleScope)

            // SY -->
            readerPreferences.pageLayout.changes()
                .drop(1)
                .onEach {
                    viewModel.setDoublePages(
                        (viewModel.state.value.viewer as? PagerViewer)
                            ?.config
                            ?.doublePages
                            ?: false,
                    )
                }
                .launchIn(lifecycleScope)

            readerPreferences.dualPageSplitPaged.changes()
                .drop(1)
                .onEach {
                    if (viewModel.state.value.viewer !is PagerViewer) return@onEach
                    reloadChapters(
                        !it &&
                            when (readerPreferences.pageLayout.get()) {
                                PagerConfig.PageLayout.DOUBLE_PAGES -> true
                                PagerConfig.PageLayout.AUTOMATIC ->
                                    resources.configuration.orientation ==
                                        Configuration.ORIENTATION_LANDSCAPE
                                else -> false
                            },
                        true,
                    )
                }
                .launchIn(lifecycleScope)
            // SY <--
        }

        /**
         * Picks background color for [ReaderActivity] based on light/dark theme preference
         */
        private fun automaticBackgroundColor(): Int {
            return if (baseContext.isNightMode()) {
                grayBackgroundColor
            } else {
                Color.WHITE
            }
        }

        /**
         * Sets the display profile to [path].
         */
        private fun setDisplayProfile(path: String) {
            val file = UniFile.fromUri(baseContext, path.toUri())
            if (file != null && file.exists()) {
                val inputStream = file.openInputStream()
                val outputStream = ByteArrayOutputStream()
                inputStream.use { input ->
                    outputStream.use { output ->
                        input.copyTo(output)
                    }
                }
                val data = outputStream.toByteArray()
                SubsamplingScaleImageView.setDisplayProfile(data)
                TachiyomiImageDecoder.displayProfile = data
            }
        }

        /**
         * Sets the keep screen on mode according to [enabled].
         */
        private fun setKeepScreenOn(enabled: Boolean) {
            if (enabled) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        /**
         * Sets the custom brightness overlay according to [enabled].
         */
        private fun setCustomBrightness(enabled: Boolean) {
            if (enabled) {
                readerPreferences.customBrightnessValue.changes()
                    .sample(100)
                    .onEach(::setCustomBrightnessValue)
                    .launchIn(lifecycleScope)
            } else {
                setCustomBrightnessValue(0)
            }
        }

        /**
         * Sets the brightness of the screen. Range is [-75, 100].
         * From -75 to -1 a semi-transparent black view is overlaid with the minimum brightness.
         * From 1 to 100 it sets that value as brightness.
         * 0 sets system brightness and hides the overlay.
         */
        private fun setCustomBrightnessValue(value: Int) {
            // Calculate and set reader brightness.
            val readerBrightness = when {
                value > 0 -> {
                    value / 100f
                }
                value < 0 -> {
                    0.01f
                }
                else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            window.attributes = window.attributes.apply { screenBrightness = readerBrightness }

            viewModel.setBrightnessOverlayValue(value)
        }
        private fun setLayerPaint(grayscale: Boolean, invertedColors: Boolean) {
            val paint = if (grayscale || invertedColors) getCombinedPaint(grayscale, invertedColors) else null
            binding.viewerContainer.setLayerType(LAYER_TYPE_HARDWARE, paint)
        }
    }

    // KMK -->
    /** Between onResume and onPause. The lifecycle's own state only becomes resumed after onResume returns. */
    private var isShown = false

    /**
     * Updates the Discord Rich Presence (RPC) status based on the current reader activity.
     *
     * @param exitingReader A boolean flag indicating whether the user is exiting the reader.
     * If true, the Discord RPC status is set to the last used screen.
     * If false, the Discord RPC status is set to the current reader activity, displaying details such as the manga title, chapter number, and chapter title.
     */
    private fun updateDiscordRPC(exitingReader: Boolean) {
        // Recreated by Android, for example when the screen rotates: the new reader shows the chapter again,
        // and the app screen would flash on the profile in between
        if (exitingReader && isChangingConfigurations) return
        // A chapter can still load after the reader was left. Showing it then would replace the update sent on leaving,
        // and it would be remembered as still open. onResume shows it when the user comes back.
        if (!exitingReader && !isShown) return

        val enabled = connectionsPreferences.enableDiscordRPC.get()
        // Built here, not in the coroutine, so it's numbered and remembered at once, see RememberedReader.
        // Nothing to show until the chapter is loaded.
        val readerData = if (!exitingReader && enabled) discordReaderData() ?: return else null
        // Must be called before launching, or leaving could be overtaken by an earlier update. Also forgotten while
        // Rich Presence is off, so turning it on doesn't bring back a chapter that was left or read before another one.
        val update = DiscordRPCService.newReaderUpdate(readerData)

        if (!enabled) return

        DiscordRPCService.discordScope.launchIO {
            try {
                if (readerData != null) {
                    DiscordRPCService.setReaderActivity(this@ReaderActivity, readerData, update = update)
                } else {
                    with(DiscordRPCService) {
                        setScreen(this@ReaderActivity, update = update)
                    }
                }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR) { "Error updating Discord RPC: ${e.message}" }
            }
        }
    }

    /** What Rich Presence shows for the chapter being read, or null while it isn't loaded yet. */
    private fun discordReaderData(): ReaderData? {
        val manga = viewModel.manga ?: return null
        val chapter = viewModel.currentChapter ?: return null

        return ReaderData(
            incognitoMode = viewModel.incognitoMode || viewModel.isNsfwForDiscord(manga.id),
            mangaId = manga.id,
            mangaTitle = manga.ogTitle,
            thumbnailUrl = manga.thumbnailUrl.takeIf { UrlUtils.isOnlineUrl(it) } ?: manga.ogThumbnailUrl,
            chapterNumber = if (connectionsPreferences.useChapterTitles.get()) {
                chapter.name
            } else {
                chapter.chapterNumber.toString()
            },
            startTimestamp = System.currentTimeMillis(),
        )
    }
    // KMK <--
}
