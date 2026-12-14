package eu.kanade.tachiyomi.ui.main

import android.animation.ValueAnimator
import android.app.SearchManager
import android.app.assist.AssistContent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.core.animation.doOnEnd
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.util.Consumer
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.interpolator.view.animation.LinearOutSlowInInterpolator
import androidx.lifecycle.lifecycleScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.NavigatorDisposeBehavior
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.presentation.components.AppStateBanners
import eu.kanade.presentation.components.DownloadedOnlyBannerBackgroundColor
import eu.kanade.presentation.components.IncognitoModeBannerBackgroundColor
import eu.kanade.presentation.components.IndexingBannerBackgroundColor
import eu.kanade.presentation.components.RestoringBannerBackgroundColor
import eu.kanade.presentation.components.SyncingBannerBackgroundColor
import eu.kanade.presentation.components.UpdatingBannerBackgroundColor
import eu.kanade.presentation.more.settings.screen.ConfigureExhDialog
import eu.kanade.presentation.more.settings.screen.about.AboutScreen.Companion.getReleaseNotes
import eu.kanade.presentation.more.settings.screen.about.WhatsNewDialog
import eu.kanade.presentation.more.settings.screen.browse.ExtensionStoresScreen
import eu.kanade.presentation.more.settings.screen.data.RestoreBackupScreen
import eu.kanade.presentation.util.AssistContentScreen
import eu.kanade.presentation.util.DefaultNavigatorScreenTransition
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.BackupRestoreStatus
import eu.kanade.tachiyomi.data.LibraryUpdateStatus
import eu.kanade.tachiyomi.data.SyncStatus
import eu.kanade.tachiyomi.data.backup.create.BackupCreateJob
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.coil.MangaCoverMetadata
import eu.kanade.tachiyomi.data.connections.discord.DiscordRPCService
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.library.LibraryUpdateJob
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.updater.AppUpdateChecker
import eu.kanade.tachiyomi.data.updater.AppUpdateJob
import eu.kanade.tachiyomi.extension.api.ExtensionApi
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceScreen
import eu.kanade.tachiyomi.ui.browse.source.feed.SourceFeedScreen
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.GlobalSearchScreen
import eu.kanade.tachiyomi.ui.deeplink.DeepLinkScreen
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.more.NewUpdateScreen
import eu.kanade.tachiyomi.ui.more.OnboardingScreen
import eu.kanade.tachiyomi.ui.more.WhatsNewScreen
import eu.kanade.tachiyomi.util.system.dpToPx
import eu.kanade.tachiyomi.util.system.isDebugBuildType
import eu.kanade.tachiyomi.util.system.isNavigationBarNeedsScrim
import eu.kanade.tachiyomi.util.system.isPreviewBuildType
import eu.kanade.tachiyomi.util.system.isReleaseBuildType
import eu.kanade.tachiyomi.util.system.updaterEnabled
import eu.kanade.tachiyomi.util.view.setComposeContent
import exh.debug.DebugToggles
import exh.eh.EHentaiUpdateWorker
import exh.log.DebugModeOverlay
import exh.source.ExhPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.migration.Migrator
import mihon.core.migration.Migrator.scope
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.backup.service.BackupPreferences
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.release.interactor.GetApplicationRelease
import tachiyomi.domain.release.model.Release
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.util.LinkedList

class MainActivity : BaseActivity() {

    private val libraryPreferences: LibraryPreferences by injectLazy()
    private val preferences: BasePreferences by injectLazy()

    // SY -->
    private val exhPreferences: ExhPreferences by injectLazy()
    // SY <--

    // KMK -->
    private val backupPreferences: BackupPreferences by injectLazy()
    private val syncPreferences: SyncPreferences by injectLazy()
    private val backupRestoreStatus: BackupRestoreStatus by injectLazy()
    private val syncStatus: SyncStatus by injectLazy()
    private val libraryUpdateStatus: LibraryUpdateStatus by injectLazy()
    // KMK <--

    private val downloadCache: DownloadCache by injectLazy()
    private val chapterCache: ChapterCache by injectLazy()

    private val getIncognitoState: GetIncognitoState by injectLazy()

    // To be checked by splash screen. If true then splash screen will be removed.
    var ready = false

    private var navigator: Navigator? = null

    // AM (CONNECTIONS) -->
    private val connectionsPreferences: ConnectionsPreferences by injectLazy()
    // <-- AM (CONNECTIONS)

    init {
        registerSecureActivity(this)
    }

    // SY -->
    // Idle-until-urgent
    private var firstPaint = false
    private val iuuQueue = LinkedList<() -> Unit>()

    private fun initWhenIdle(task: () -> Unit) {
        // Avoid sync issues by enforcing main thread
        if (Looper.myLooper() != Looper.getMainLooper()) {
            throw IllegalStateException("Can only be called on main thread!")
        }

        if (firstPaint) {
            task()
        } else {
            iuuQueue += task
        }
    }

    private var runExhConfigureDialog by mutableStateOf(false)
    // SY <--

    override fun onCreate(savedInstanceState: Bundle?) {
        val isLaunch = savedInstanceState == null

        // Prevent splash screen showing up on configuration changes
        val splashScreen = if (isLaunch) installSplashScreen() else null

        super.onCreate(savedInstanceState)

        val didMigration = if (isLaunch) {
            Migrator.awaitAndRelease()
        } else {
            false
        }

        // Do not let the launcher create a new activity http://stackoverflow.com/questions/16283079
        if (!isTaskRoot) {
            finish()
            return
        }

        // SY -->
        @Suppress("KotlinConstantConditions")
        val hasDebugOverlay = (isDebugBuildType || BuildConfig.BUILD_TYPE == "releaseTest")
        // SY <--

        setComposeContent {
            val context = LocalContext.current

            var incognito by remember { mutableStateOf(getIncognitoState.await(null)) }
            val downloadOnly by preferences.downloadedOnly.collectAsState()
            val indexing by downloadCache.isInitializing.collectAsState()
            // KMK -->
            val restoringState by backupRestoreStatus.isRunning.collectAsState()
            val syncingState by syncStatus.isRunning.collectAsState()
            val updatingState by libraryUpdateStatus.isRunning.collectAsState()
            val restoringProgressBanner by backupPreferences.showRestoringProgressBanner.collectAsState()
            val syncingProgressBanner by syncPreferences.showSyncingProgressBanner.collectAsState()
            val updatingProgressBanner by libraryPreferences.showUpdatingProgressBanner.collectAsState()
            val restoring = restoringState && restoringProgressBanner
            val syncing = syncingState && syncingProgressBanner
            val updating = updatingState && updatingProgressBanner
            val restoringProgress by backupRestoreStatus.progress.collectAsState()
            val syncingProgress by syncStatus.progress.collectAsState()
            val updatingProgress by libraryUpdateStatus.progress.collectAsState()
            // KMK <--

            val isSystemInDarkTheme = isSystemInDarkTheme()
            val statusBarBackgroundColor = when {
                // KMK -->
                updating -> UpdatingBannerBackgroundColor
                syncing -> SyncingBannerBackgroundColor
                restoring -> RestoringBannerBackgroundColor
                // KMK <--
                indexing -> IndexingBannerBackgroundColor
                downloadOnly -> DownloadedOnlyBannerBackgroundColor
                incognito -> IncognitoModeBannerBackgroundColor
                else -> MaterialTheme.colorScheme.surface
            }
            LaunchedEffect(isSystemInDarkTheme, statusBarBackgroundColor) {
                // Draw edge-to-edge and set system bars color to transparent
                val lightStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK)
                val darkStyle = SystemBarStyle.dark(Color.TRANSPARENT)
                enableEdgeToEdge(
                    statusBarStyle = if (statusBarBackgroundColor.luminance() > 0.5) lightStyle else darkStyle,
                    navigationBarStyle = if (isSystemInDarkTheme) darkStyle else lightStyle,
                )
            }

            // KMK -->
            // Moved above Navigator so CheckForUpdates can wait for the just-updated dialog
            val previewLastVersion = Injekt.get<PreferenceStore>().getInt(
                Preference.appStateKey("preview_last_version_code"),
                0,
            )
            val previewCurrentVersion = BuildConfig.COMMIT_COUNT.toInt()
            // The What's new lookup state lives in WhatsNewPending (below): it runs on Migrator.scope and
            // outlives this activity, so neither the result nor the in-flight flag can stay in composition
            // state captured by the lookup's callbacks.

            // Saved so the just-updated dialog survives recreation (didMigration is false then), and a
            // pending app update keeps waiting for it
            var showChangelog by rememberSaveable {
                mutableStateOf(
                    (isReleaseBuildType && didMigration) ||
                        (isPreviewBuildType && previewCurrentVersion > previewLastVersion.get()),
                )
            }
            previewLastVersion.set(previewCurrentVersion)
            // KMK <--

            Navigator(
                screen = HomeScreen,
                disposeBehavior = NavigatorDisposeBehavior(disposeNestedNavigators = false, disposeSteps = true),
            ) { navigator ->
                LaunchedEffect(navigator) {
                    this@MainActivity.navigator = navigator

                    if (isLaunch) {
                        // Set start screen
                        handleIntentAction(intent, navigator)

                        // Reset Incognito Mode on relaunch
                        preferences.incognitoMode.set(false)

                        // SY -->
                        initWhenIdle {
                            // Upload settings
                            if (exhPreferences.enableExhentai.get() &&
                                exhPreferences.exhShowSettingsUploadWarning.get()
                            ) {
                                runExhConfigureDialog = true
                            }
                            // Scheduler uploader job if required

                            EHentaiUpdateWorker.scheduleBackground(this@MainActivity)
                        }
                        // SY <--
                    }
                }
                LaunchedEffect(navigator.lastItem) {
                    (
                        (navigator.lastItem as? BrowseSourceScreen)?.sourceId
                            // KMK -->
                            ?: (navigator.lastItem as? SourceFeedScreen)?.sourceId
                        // KMK <--
                        )
                        .let(getIncognitoState::subscribe)
                        .collectLatest { incognito = it }
                }

                val scaffoldInsets = WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)
                Scaffold(
                    topBar = {
                        AppStateBanners(
                            downloadedOnlyMode = downloadOnly,
                            incognitoMode = incognito,
                            indexing = indexing,
                            // KMK -->
                            restoring = restoring,
                            syncing = syncing,
                            updating = updating,
                            progress = updatingProgress.takeIf { updating }
                                ?: syncingProgress.takeIf { syncing }
                                ?: restoringProgress.takeIf { restoring },
                            // KMK <--
                            modifier = Modifier.windowInsetsPadding(scaffoldInsets),
                        )
                    },
                    contentWindowInsets = scaffoldInsets,
                ) { contentPadding ->
                    // Consume insets already used by app state banners
                    Box {
                        // Shows current screen
                        DefaultNavigatorScreenTransition(
                            navigator = navigator,
                            modifier = Modifier
                                .padding(contentPadding)
                                .consumeWindowInsets(contentPadding),
                        )

                        // Draw navigation bar scrim when needed
                        if (remember { isNavigationBarNeedsScrim() }) {
                            Spacer(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .windowInsetsBottomHeight(WindowInsets.navigationBars)
                                    .alpha(0.8f)
                                    .background(MaterialTheme.colorScheme.surfaceContainer),
                            )
                        }
                    }
                }

                // Pop source-related screens when incognito mode is turned off
                LaunchedEffect(Unit) {
                    preferences.incognitoMode.changes()
                        .drop(1)
                        .filter { !it }
                        .onEach {
                            val currentScreen = navigator.lastItem
                            if (currentScreen is BrowseSourceScreen ||
                                (currentScreen is MangaScreen && currentScreen.fromSource)
                            ) {
                                navigator.popUntilRoot()
                            }
                        }
                        .launchIn(this)

                    // AM (DISCORD) -->
                    connectionsPreferences.enableDiscordRPC.changes()
                        .drop(1)
                        .onEach {
                            if (it) {
                                DiscordRPCService.start(this@MainActivity.applicationContext)
                            } else {
                                DiscordRPCService.stop(this@MainActivity.applicationContext, 0L)
                            }
                        }.launchIn(this)

                    connectionsPreferences.discordRPCStatus.changes()
                        .drop(1)
                        .onEach {
                            with(DiscordRPCService) {
                                discordScope.launchIO {
                                    restart(this@MainActivity.applicationContext)
                                }
                            }
                        }.launchIn(this)
                    // <-- AM (DISCORD)
                }

                HandleOnNewIntent(context = context, navigator = navigator)

                // KMK -->
                RearmJobs()
                // KMK <--
                CheckForUpdates(
                    // KMK -->
                    // Upstream skips CheckForUpdates on recreation; it stays composed here so a saved
                    // pendingUpdate is still shown, and only the checks run on launch
                    isLaunch = isLaunch,
                    isShowingWhatsNew = {
                        showChangelog || WhatsNewPending.isChecking || WhatsNewPending.release != null
                    },
                    // KMK <--
                )
                // KMK -->
                // Push from this navigator, so a lookup that finished after recreation still shows.
                LaunchedEffect(WhatsNewPending.release) {
                    val release = WhatsNewPending.release ?: return@LaunchedEffect
                    navigator.push(
                        WhatsNewScreen(
                            currentVersion = BuildConfig.VERSION_NAME,
                            versionName = release.version,
                            changelogInfo = release.info,
                            releaseLink = release.releaseLink,
                        ),
                    )
                    WhatsNewPending.release = null
                }
                // KMK <--
                ShowOnboarding()
            }

            // SY -->
            if (hasDebugOverlay) {
                val isDebugOverlayEnabled by remember {
                    DebugToggles.ENABLE_DEBUG_OVERLAY.asPref(lifecycleScope)
                }
                if (isDebugOverlayEnabled) {
                    DebugModeOverlay()
                }
            }
            // SY <--

            if (showChangelog) {
                // KMK -->
                WhatsNewDialog(
                    onDismissRequest = { showChangelog = false },
                    onOpenWhatsNew = {
                        showChangelog = false
                        if (!WhatsNewPending.isChecking) {
                            // Set before launching so a pending app update waits for the What's new screen
                            WhatsNewPending.isChecking = true
                            scope.launch {
                                getReleaseNotes(
                                    context = context,
                                    onAvailableUpdate = { result ->
                                        // Process-wide holder, pushed by the current navigator above: this
                                        // callback may run after the launching activity was recreated, when
                                        // composition state it captured belongs to the dead activity.
                                        WhatsNewPending.release = result.release
                                    },
                                    onFinish = {
                                        WhatsNewPending.isChecking = false
                                    },
                                )
                            }
                        }
                    },
                )
                // KMK <--
            }
            // SY -->
            ConfigureExhDialog(run = runExhConfigureDialog, onRunning = { runExhConfigureDialog = false })
            // SY <--
        }

        val startTime = System.currentTimeMillis()
        splashScreen?.setKeepOnScreenCondition {
            val elapsed = System.currentTimeMillis() - startTime
            elapsed <= SPLASH_MIN_DURATION || (!ready && elapsed <= SPLASH_MAX_DURATION)
        }
        setSplashScreenExitAnimation(splashScreen)

        if (isLaunch && libraryPreferences.autoClearChapterCache.get()) {
            lifecycleScope.launchIO {
                chapterCache.clear()
            }
        }
    }

    // KMK -->
    override fun onPause() {
        super.onPause()
        MangaCoverMetadata.savePrefs()
    }
    // KMK <--

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        when (val screen = navigator?.lastItem) {
            is AssistContentScreen -> {
                screen.onProvideAssistUrl()?.let { outContent.webUri = it.toUri() }
            }
        }
    }

    override fun reportFullyDrawn() {
        try {
            super.reportFullyDrawn()
        } catch (e: SecurityException) {
            // Some Samsung Android 9 to 11 builds deny the platform's fully drawn broadcast
            // and the report only feeds startup metrics, so it shouldn't crash the app
            logcat(LogPriority.WARN, e)
        }
    }

    @Composable
    private fun HandleOnNewIntent(context: Context, navigator: Navigator) {
        LaunchedEffect(Unit) {
            callbackFlow {
                val componentActivity = context as ComponentActivity
                val consumer = Consumer<Intent> { trySend(it) }
                componentActivity.addOnNewIntentListener(consumer)
                awaitClose { componentActivity.removeOnNewIntentListener(consumer) }
            }
                .collectLatest { handleIntentAction(it, navigator) }
        }
    }

    // KMK -->
    @Composable
    private fun RearmJobs() {
        val context = LocalContext.current

        LaunchedEffect(Unit) {
            launchIO {
                try {
                    if (!LibraryUpdateJob.isPeriodicUpdateScheduled(context)) {
                        LibraryUpdateJob.setupTask(context)
                    }
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            stringResource(KMR.strings.job_failed_schedule_update_check, stringResource(MR.strings.unknown_error)),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
                try {
                    if (!BackupCreateJob.isPeriodicBackupScheduled(context)) {
                        BackupCreateJob.setupTask(context)
                    }
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            stringResource(KMR.strings.job_failed_schedule_backup_check, stringResource(MR.strings.unknown_error)),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
    }
    // KMK <--

    @Composable
    private fun CheckForUpdates(
        // KMK -->
        isLaunch: Boolean,
        isShowingWhatsNew: () -> Boolean,
        // KMK <--
    ) {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow

        // KMK -->
        // Saved so a found update keeps waiting for the just-updated dialog if the activity is
        // recreated, as the recreated activity doesn't check again
        var pendingUpdate by rememberSaveable(stateSaver = PendingReleaseSaver) {
            mutableStateOf<Release?>(null)
        }
        // KMK <--

        // App updates
        LaunchedEffect(Unit) {
            if (updaterEnabled /* KMK --> */ && isLaunch /* KMK <-- */) {
                try {
                    // KMK -->
                    AppUpdateJob.setupTask(context)
                    // KMK <--
                    val result = AppUpdateChecker().checkForUpdate(context)
                    if (result is GetApplicationRelease.Result.NewUpdate) {
                        // KMK -->
                        // Pushed by the LaunchedEffect(pendingUpdate) below
                        pendingUpdate = result.release
                        // KMK <--
                    }
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e)
                }
            }
        }

        // KMK -->
        LaunchedEffect(pendingUpdate) {
            val release = pendingUpdate ?: return@LaunchedEffect
            // Show the new update after the just-updated dialog and What's new screen
            snapshotFlow { isShowingWhatsNew() || navigator.items.any { it is WhatsNewScreen } }
                .first { !it }
            val updateScreen = NewUpdateScreen(
                versionName = release.version,
                changelogInfo = release.info,
                releaseLink = release.releaseLink,
                downloadLink = release.downloadLink,
            )
            navigator.push(updateScreen)
            pendingUpdate = null
        }
        // KMK <--

        // Extensions updates
        LaunchedEffect(Unit) {
            // KMK -->
            if (!isLaunch) return@LaunchedEffect
            // KMK <--
            try {
                ExtensionApi().checkForUpdates(context)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
            }
        }
    }

    @Composable
    private fun ShowOnboarding() {
        val navigator = LocalNavigator.currentOrThrow

        LaunchedEffect(Unit) {
            if (!preferences.shownOnboardingFlow.get() && navigator.lastItem !is OnboardingScreen) {
                navigator.push(OnboardingScreen())
            }
        }
    }

    /**
     * Sets custom splash screen exit animation on devices prior to Android 12.
     *
     * When custom animation is used, status and navigation bar color will be set to transparent and will be restored
     * after the animation is finished.
     */
    @Suppress("Deprecation")
    private fun setSplashScreenExitAnimation(splashScreen: SplashScreen?) {
        val root = findViewById<View>(android.R.id.content)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && splashScreen != null) {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT

            splashScreen.setOnExitAnimationListener { splashProvider ->
                // For some reason the SplashScreen applies (incorrect) Y translation to the iconView
                splashProvider.iconView.translationY = 0F

                val activityAnim = ValueAnimator.ofFloat(1F, 0F).apply {
                    interpolator = LinearOutSlowInInterpolator()
                    duration = SPLASH_EXIT_ANIM_DURATION
                    addUpdateListener { va ->
                        val value = va.animatedValue as Float
                        root.translationY = value * 16.dpToPx
                    }
                }

                val splashAnim = ValueAnimator.ofFloat(1F, 0F).apply {
                    interpolator = FastOutSlowInInterpolator()
                    duration = SPLASH_EXIT_ANIM_DURATION
                    addUpdateListener { va ->
                        val value = va.animatedValue as Float
                        splashProvider.view.alpha = value
                    }
                    doOnEnd {
                        splashProvider.remove()
                    }
                }

                activityAnim.start()
                splashAnim.start()
            }
        }
    }

    private fun handleIntentAction(intent: Intent, navigator: Navigator): Boolean {
        val notificationId = intent.getIntExtra("notificationId", -1)
        if (notificationId > -1) {
            NotificationReceiver.dismissNotification(
                applicationContext,
                notificationId,
                intent.getIntExtra("groupId", 0),
            )
        }

        val tabToOpen = when (intent.action) {
            Constants.SHORTCUT_LIBRARY -> HomeScreen.Tab.Library()
            Constants.SHORTCUT_MANGA -> {
                val idToOpen = intent.extras?.getLong(Constants.MANGA_EXTRA) ?: return false
                navigator.popUntilRoot()
                HomeScreen.Tab.Library(idToOpen)
            }
            Constants.SHORTCUT_UPDATES -> HomeScreen.Tab.Updates
            Constants.SHORTCUT_HISTORY -> HomeScreen.Tab.History
            Constants.SHORTCUT_SOURCES -> HomeScreen.Tab.Browse(false)
            Constants.SHORTCUT_EXTENSIONS -> HomeScreen.Tab.Browse(true)
            Constants.SHORTCUT_DOWNLOADS -> {
                navigator.popUntilRoot()
                HomeScreen.Tab.More(toDownloads = true)
            }
            // KMK -->
            Constants.SHORTCUT_LIBRARY_UPDATE_ERRORS -> {
                navigator.popUntilRoot()
                HomeScreen.Tab.More(toDownloads = false, toLibraryUpdateErrors = true)
            }
            Constants.SHORTCUT_MANGADEX_SETTINGS -> {
                navigator.popUntilRoot()
                HomeScreen.Tab.More(toDownloads = false, toMangadexSettings = true)
            }
            // KMK <--
            Intent.ACTION_SEARCH, Intent.ACTION_SEND, "com.google.android.gms.actions.SEARCH_ACTION" -> {
                // If the intent match the "standard" Android search intent
                // or the Google-specific search intent (triggered by saying or typing "search *query* on *Tachiyomi*" in Google Search/Google Assistant)

                // Get the search query provided in extras, and if not null, perform a global search with it.
                val query = intent.getStringExtra(SearchManager.QUERY) ?: intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!query.isNullOrEmpty()) {
                    navigator.popUntilRoot()
                    navigator.push(DeepLinkScreen(query))
                }
                null
            }
            INTENT_SEARCH -> {
                val query = intent.getStringExtra(INTENT_SEARCH_QUERY)
                if (!query.isNullOrEmpty()) {
                    val filter = intent.getStringExtra(INTENT_SEARCH_FILTER)
                    navigator.popUntilRoot()
                    navigator.push(GlobalSearchScreen(query, filter))
                }
                null
            }
            Intent.ACTION_VIEW -> {
                // Handling opening of backup files
                if (intent.data.toString().endsWith(".tachibk")) {
                    navigator.popUntilRoot()
                    navigator.push(RestoreBackupScreen(intent.data.toString()))
                }
                // Deep link to add extension store
                else if (intent.isAddExtensionStoreIntent()) {
                    intent.data?.getQueryParameter("url")?.let { repoUrl ->
                        navigator.popUntilRoot()
                        navigator.push(ExtensionStoresScreen(repoUrl))
                    }
                }
                null
            }
            else -> return false
        }

        if (tabToOpen != null) {
            lifecycleScope.launch { HomeScreen.openTab(tabToOpen) }
        }

        ready = true
        return true
    }

    private fun Intent.isAddExtensionStoreIntent(): Boolean {
        return (scheme == "tachiyomi" && data?.host == "add-repo") ||
            (scheme == "mihon" && data?.host == "extension-store")
    }

    companion object {
        const val INTENT_SEARCH = "eu.kanade.tachiyomi.SEARCH"
        const val INTENT_SEARCH_QUERY = "query"
        const val INTENT_SEARCH_FILTER = "filter"
    }
}

// Splash screen
private const val SPLASH_MIN_DURATION = 500 // ms
private const val SPLASH_MAX_DURATION = 5000 // ms
private const val SPLASH_EXIT_ANIM_DURATION = 400L // ms

// KMK -->
/**
 * What's new lookup state that outlives activity instances. The lookup runs on `Migrator.scope`, so its
 * callbacks can fire after the launching activity was recreated and captured composition state is dead;
 * holding the flag and result here lets the recreated composition observe and push them. Lost on process
 * death, where the restored dialog simply lets the user tap again.
 */
private object WhatsNewPending {
    var isChecking by mutableStateOf(false)
    var release by mutableStateOf<Release?>(null)
}

private val PendingReleaseSaver = listSaver<Release?, String>(
    save = { release ->
        release?.let { listOf(it.version, it.info, it.releaseLink, it.downloadLink) }.orEmpty()
    },
    restore = { saved ->
        saved.takeIf { it.size == 4 }?.let { (version, info, releaseLink, downloadLink) ->
            Release(version = version, info = info, releaseLink = releaseLink, downloadLink = downloadLink)
        }
    },
)
// KMK <--
