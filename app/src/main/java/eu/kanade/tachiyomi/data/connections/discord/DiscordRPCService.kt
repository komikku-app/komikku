// AM (DISCORD) -->

// Taken from Animiru. Thank you Quickdev for permission!
// Much improved by Cuong-Tran

package eu.kanade.tachiyomi.data.connections.discord

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import androidx.compose.ui.util.fastAny
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.connections.ConnectionsManager
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.toast
import exh.log.xLogE
import exh.log.xLogW
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category.Companion.UNCATEGORIZED_ID
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import timber.log.Timber
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import kotlin.math.ceil
import kotlin.math.floor

class DiscordRPCService : Service() {

    private val connectionsManager: ConnectionsManager by injectLazy()

    // KMK -->
    private var lastStartId = 0
    // KMK <--

    override fun onCreate() {
        super.onCreate()
        Timber.tag(TAG).i("Starting Discord RPC service")

        // KMK -->
        // Show notification and enter foreground before anything else, stopping without it crashes the app
        notification(this)
        // KMK <--

        val token = connectionsPreferences.connectionsToken(connectionsManager.discord).get()

        // KMK -->
        // Create RPC client only if token is valid
        if (token.isBlank()) {
            Timber.tag(TAG).w("Discord RPC disabled due to missing token")
            connectionsPreferences.enableDiscordRPC.set(false)
            stopSelf()
            return
        }
        // KMK <--

        // KMK -->
        // Turned off while this service was starting, stop() leaves it to us then
        if (!connectionsPreferences.enableDiscordRPC.get()) {
            stopSelf()
            return
        }
        // KMK <--

        val status = when (connectionsPreferences.discordRPCStatus.get()) {
            -1 -> "dnd"
            0 -> "idle"
            else -> "online"
        }

        try {
            // KMK -->
            rpc = DiscordRPC(token, status, ::onConnectionRejected)
            // KMK <--

            // KMK -->
            try {
                // KMK -->
                requestLastPresence(this@DiscordRPCService)
                // KMK <--
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Error setting initial screen: ${e.message}")
                stopSelf()
            }
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to initialize Discord RPC: ${e.message}")
            connectionsPreferences.enableDiscordRPC.set(false)
            stopSelf()
        }
        // KMK <--
    }

    override fun onDestroy() {
        NotificationReceiver.dismissNotification(this, Notifications.ID_DISCORD_RPC)
        rpc?.run {
            closeRPC()
            rpc = null
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // KMK -->
        lastStartId = startId
        // KMK <--
        when (intent?.action) {
            ACTION_RESTART -> restartRPC()
        }
        // KMK -->
        // If the app crashes or is killed, don't let Android bring Rich Presence back while the app is closed.
        // start() does it when the app is opened again.
        return START_NOT_STICKY
        // KMK <--
    }

    private fun restartRPC() {
        try {
            Timber.tag(TAG).i("Restarting Discord RPC service")
            // Close existing RPC connection
            rpc?.closeRPC()
            rpc = null
            // KMK -->
            // Give the token another chance, it's set again if Discord still refuses it
            rejectedToken = null

            // Turned off after this restart was requested
            if (!connectionsPreferences.enableDiscordRPC.get()) {
                stopSelf()
                return
            }
            // KMK <--

            // Get fresh token and status
            val token = connectionsPreferences.connectionsToken(connectionsManager.discord).get()
            if (token.isBlank()) {
                Timber.tag(TAG).w("Discord RPC restart failed due to missing token")
                stopSelf()
                return
            }

            val status = when (connectionsPreferences.discordRPCStatus.get()) {
                -1 -> "dnd"
                0 -> "idle"
                else -> "online"
            }

            // Reinitialize RPC
            // KMK -->
            rpc = DiscordRPC(token, status, ::onConnectionRejected)
            requestLastPresence(this@DiscordRPCService)
            // KMK <--
            Timber.tag(TAG).i("Discord RPC restarted successfully")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to restart Discord RPC: ${e.message}")
            stopSelf()
        }
    }

    // KMK -->
    /** Stops until another token is used or the user turns Rich Presence off and on, see [rejectedToken]. */
    private fun onConnectionRejected(rejectedRpc: DiscordRPC, code: Int) {
        ContextCompat.getMainExecutor(this).execute {
            // Already stopped, or restarted with another account
            if (rpc !== rejectedRpc) return@execute

            xLogE("Discord refused the Rich Presence connection: $code")
            rejectedToken = rejectedRpc.token
            val message = if (code == DiscordWebSocketImpl.CLOSE_AUTHENTICATION_FAILED) {
                stringResource(KMR.strings.discord_rpc_login_rejected)
            } else {
                stringResource(KMR.strings.discord_rpc_connection_refused, code)
            }
            toast(message, Toast.LENGTH_LONG)
            // Keeps running if a restart, like after switching accounts, is already on its way
            stopSelf(lastStartId)
        }
    }
    // KMK <--

    private fun notification(context: Context) {
        // KMK -->
        val stopIntent = NotificationReceiver.stopDiscordRPCService(context)
        // KMK <--

        val builder = context.notificationBuilder(Notifications.CHANNEL_DISCORD_RPC) {
            setSmallIcon(R.drawable.ic_discord_24dp)
            setColor(ContextCompat.getColor(context, R.color.ic_launcher))
            setLargeIcon(BitmapFactory.decodeResource(context.resources, R.drawable.komikku))
            // KMK -->
            setContentText(context.stringResource(KMR.strings.pref_discord_rpc))
            // KMK <--
            // KMK -->
            setContentTitle(context.stringResource(MR.strings.app_name))
            addAction(R.drawable.ic_close_24dp, context.stringResource(SYMR.strings.action_stop), stopIntent)
            // KMK <--
            setAutoCancel(false)
            setOngoing(true)
            setUsesChronometer(true)
        }

        startForeground(Notifications.ID_DISCORD_RPC, builder.build())
    }

    companion object {

        private val connectionsPreferences: ConnectionsPreferences by injectLazy()

        private var rpc: DiscordRPC? = null
        private val handler = Handler(Looper.getMainLooper())
        private val job = SupervisorJob()
        internal val discordScope = CoroutineScope(Dispatchers.IO + job)

        private const val ACTION_RESTART = "eu.kanade.tachiyomi.DISCORD_RPC_RESTART"

        // KMK -->
        /**
         * The last token Discord refused. [start] skips it, or it would be refused again every time the app
         * is opened. The setting stays on, so Rich Presence is back after logging in or switching accounts.
         */
        private var rejectedToken: String? = null
        // KMK <--

        fun start(context: Context, connectionsManager: ConnectionsManager = Injekt.get()) {
            handler.removeCallbacksAndMessages(null)
            val token = connectionsPreferences.connectionsToken(connectionsManager.discord).get()
            if (connectionsPreferences.enableDiscordRPC.get()) {
                if (token.isBlank()) {
                    Timber.tag(TAG).w("Discord RPC not started due to missing token")
                    connectionsPreferences.enableDiscordRPC.set(false)
                    // KMK -->
                } else if (token == rejectedToken) {
                    xLogW("Discord RPC not started because Discord refused this token")
                    // KMK <--
                } else if (rpc == null) {
                    since = System.currentTimeMillis()
                    // KMK -->
                    try {
                        context.startForegroundService(Intent(context, DiscordRPCService::class.java))
                    } catch (e: Exception) {
                        // Android refuses it when the app was left in the meantime
                        Timber.tag(TAG).e(e, "Failed to start Discord RPC service: ${e.message}")
                    }
                    // KMK <--
                }
            }
        }

        // KMK -->
        private fun stopNow(context: Context) {
            // Stopping a service that is still starting crashes the app. It stops itself then, see onCreate.
            val currentRpc = rpc ?: return
            // Don't stop it with an intent: if the service is already gone, that creates it again,
            // and Android may not let it enter the foreground anymore
            context.stopService(Intent(context, DiscordRPCService::class.java))
            // The service is destroyed a moment later. Until then start() would think it's still running
            // and not start it again.
            currentRpc.closeRPC()
            rpc = null
        }
        // KMK <--

        fun stop(context: Context, delay: Long = 30000L) {
            handler.removeCallbacksAndMessages(null)
            // KMK -->
            if (delay > 0) {
                handler.postDelayed({ stopNow(context) }, delay)
            } else {
                // Turned off or restarted by the user, so try any token again next time
                rejectedToken = null
                stopNow(context)
            }
            // KMK <--
        }

        // KMK -->
        /** Call it on the main thread, so the app can't be opened or left halfway through. */
        // KMK <--
        fun restart(context: Context, connectionsManager: ConnectionsManager = Injekt.get()) {
            val token = connectionsPreferences.connectionsToken(connectionsManager.discord).get()
            if (connectionsPreferences.enableDiscordRPC.get() && token.isNotBlank()) {
                // KMK -->
                // A login can finish after the app was left. Restarting then would cancel the stop scheduled by App,
                // so stop right away instead, and the next start uses the new token.
                if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    handler.removeCallbacksAndMessages(null)
                    context.stopService(Intent(context, DiscordRPCService::class.java))
                    // The service is destroyed a moment later. Until then start() would think it's still running
                    // and not start it again.
                    rpc?.closeRPC()
                    rpc = null
                    return
                }
                // KMK <--
                val restartIntent = Intent(context, DiscordRPCService::class.java).apply {
                    action = ACTION_RESTART
                }
                try {
                    context.startForegroundService(restartIntent)
                } catch (e: Exception) {
                    Timber.tag(TAG).e(e, "Failed to send restart intent: ${e.message}")
                    // Fallback to stop/start if service isn't running
                    stop(context, 0L)
                    handler.postDelayed({ start(context, connectionsManager) }, 1000L)
                }
            } else if (token.isBlank()) {
                Timber.tag(TAG).w("Discord RPC not started due to missing token")
                connectionsPreferences.enableDiscordRPC.set(false)
            }
        }

        private var since = 0L

        private var lastUsedScreen = DiscordScreen.APP
            set(value) {
                // Only update if the new screen is not a media/webview screen
                if (value !in listOf(DiscordScreen.MANGA, DiscordScreen.WEBVIEW)) {
                    field = value
                }
            }

        private const val MP_PREFIX = "mp:"
        private const val EXTERNAL_PREFIX = "external/"
        private val json = Json {
            encodeDefaults = true
            allowStructuredMapKeys = true
            ignoreUnknownKeys = true
        }

        private const val TAG = "DiscordRPCService"

        // KMK -->
        /** Covers whose Discord address is kept, enough for every entry of a few days' reading. */
        private const val THUMBNAIL_CACHE_SIZE = 50

        private val updateOrder = PresenceUpdateOrder()

        /** Call it when the update is requested, not when it's ready. */
        internal fun newUpdate(): Long = updateOrder.next()

        /** Deciding whether to show a screen and sending it must not be split by another update. */
        private val presenceLock = Mutex()

        /** The update that last set [lastUsedScreen]. */
        private var lastUsedScreenUpdate = 0L

        /**
         * Sets [discordScreen], or the last screen if it's null, numbered now rather than once the coroutine runs:
         * a screen that waits to run must not replace an update asked for after it.
         */
        internal fun requestScreen(context: Context, discordScreen: DiscordScreen? = null) {
            val update = newUpdate()
            discordScope.launchIO { setScreen(context, discordScreen ?: lastUsedScreen, update = update) }
        }

        private val rememberedReader = RememberedReader(updateOrder)

        /**
         * Numbers an update of the app's reader, like [newUpdate], and remembers [readerData]: what it shows, or null
         * when it's left. See [RememberedReader].
         */
        internal fun newReaderUpdate(readerData: ReaderData?): Long = rememberedReader.next(readerData)

        /** After a start or restart: the chapter, if the reader still shows one, or else the last screen. */
        private fun requestLastPresence(context: Context) {
            val (reader, update) = rememberedReader.forRestart()
            discordScope.launchIO {
                if (reader != null) {
                    // Without a cover, it shows the last screen instead
                    setReaderActivity(context, reader, update = update)
                } else {
                    setScreen(context, update = update)
                }
            }
        }
        // KMK <--

        internal suspend fun setScreen(
            context: Context,
            discordScreen: DiscordScreen = lastUsedScreen,
            readerData: ReaderData = ReaderData(),
            sinceTime: Long = since,
            // KMK -->
            update: Long = newUpdate(),
        ) {
            presenceLock.withLock { showScreen(context, discordScreen, readerData, sinceTime, update) }
        }

        private suspend fun showScreen(
            context: Context,
            discordScreen: DiscordScreen,
            readerData: ReaderData,
            sinceTime: Long,
            update: Long,
            // KMK <--
        ) {
            rpc ?: return
            // KMK -->
            // Don't cancel a delayed stop here: screens also call this when they are closed after leaving the app,
            // and Rich Presence would never stop then. start() cancels it when the app is opened again.
            // KMK <--

            // KMK -->
            // An older request that runs late mustn't change the screen to go back to. MANGA and WEBVIEW aren't kept.
            if (update > lastUsedScreenUpdate) {
                lastUsedScreen = discordScreen
                if (lastUsedScreen == discordScreen) lastUsedScreenUpdate = update
            }

            // The reader was left or updated again while this was waiting for the thumbnail
            if (!updateOrder.tryApply(update)) return
            // KMK <--

            // KMK -->
            val showProgress = connectionsPreferences.discordShowProgress.get()
            val showTimestamp = connectionsPreferences.discordShowTimestamp.get()

            val (title, state, imageUrl) = when (discordScreen) {
                DiscordScreen.MANGA -> Triple(
                    readerData.mangaTitle,
                    readerData.chapterNumber.takeIf { showProgress },
                    readerData.thumbnailUrl ?: discordScreen.imageUrl,
                )
                else -> Triple(
                    null,
                    // KMK -->
                    context.stringResource(discordScreen.text),
                    // KMK <--
                    discordScreen.imageUrl,
                )
            }

            val timestamps = if (showTimestamp) {
                when (discordScreen) {
                    DiscordScreen.MANGA -> Activity.Timestamps(
                        start = readerData.startTimestamp ?: since,
                    )
                    else -> Activity.Timestamps(start = sinceTime)
                }
            } else {
                null
            }
            // KMK <--

            updateDiscordRPC(
                context = context,
                discordScreen = discordScreen,
                // KMK -->
                title = title,
                state = state,
                imageUrl = imageUrl,
                timestamps = timestamps,
                // KMK <--
            )
        }

        private suspend fun updateDiscordRPC(
            context: Context,
            discordScreen: DiscordScreen,
            // KMK -->
            title: String? = null,
            state: String?,
            imageUrl: String,
            timestamps: Activity.Timestamps?,
            sinceTime: Long = since,
            appName: String = context.stringResource(MR.strings.app_name),
            // KMK <--
        ) {
            val customMessage = connectionsPreferences.discordCustomMessage.get()
            val showButtons = connectionsPreferences.discordShowButtons.get()
            val showDownloadButton = connectionsPreferences.discordShowDownloadButton.get()
            val showDiscordButton = connectionsPreferences.discordShowDiscordButton.get()

            val name = title ?: appName
            val details = customMessage.takeIf { it.isNotBlank() }
                ?: title
                // KMK -->
                ?: context.stringResource(discordScreen.details)
            // KMK <--

            // Build buttons only if needed
            val buttonLabels = mutableListOf<String>().apply {
                if (showButtons) {
                    if (showDownloadButton) add(/* KMK --> */context.stringResource(DOWNLOAD_BUTTON_LABEL_RES, appName)/* KMK <-- */)
                    if (showDiscordButton) add(DISCORD_BUTTON_LABEL)
                }
            }

            val buttonUrls = mutableListOf<String>().apply {
                if (showButtons) {
                    if (showDownloadButton) add(DOWNLOAD_BUTTON_URL)
                    if (showDiscordButton) add(DISCORD_BUTTON_URL)
                }
            }

            val metadata = if (buttonLabels.isNotEmpty()) {
                Activity.Metadata(buttonUrls = buttonUrls)
            } else {
                null
            }

            rpc?.updateRPC(
                activity = Activity(
                    name = name,
                    details = details,
                    state = state,
                    type = ActivityType.WATCHING.value,
                    timestamps = timestamps,
                    assets = Activity.Assets(
                        largeImage = "$MP_PREFIX$imageUrl",
                        smallImage = "$MP_PREFIX${DiscordScreen.APP.imageUrl}",
                        // KMK -->
                        largeText = context.stringResource(
                            KMR.strings.discord_status_description,
                            context.stringResource(discordScreen.details),
                            title ?: context.stringResource(discordScreen.text),
                        ),
                        smallText = context.stringResource(KMR.strings.discord_app_description),
                        // KMK <--
                    ),
                    buttons = buttonLabels.takeIf { it.isNotEmpty() },
                    metadata = metadata,
                ),
                since = sinceTime,
            )
        }

        internal suspend fun setReaderActivity(
            context: Context,
            readerData: ReaderData = ReaderData(),
            // KMK -->
            update: Long = newUpdate(),
            // KMK <--
        ) {
            // Early return if any required data is missing
            if (rpc == null) {
                Timber.tag(TAG).w("RPC client is null, skipping reader activity update")
                return
            }

            if (readerData.thumbnailUrl == null || readerData.mangaId == null) {
                Timber.tag(TAG).w("Missing required data for reader activity: thumbnailUrl=${readerData.thumbnailUrl}, mangaId=${readerData.mangaId}")
                // KMK -->
                // The profile mustn't keep an earlier chapter
                setScreen(context, update = update)
                // KMK <--
                return
            }

            try {
                val categories = getCategories(readerData.mangaId)
                val discordIncognito = isIncognito(categories, readerData.incognitoMode)

                val mangaTitle = readerData.mangaTitle.takeUnless { discordIncognito }
                val chapterNumber = getFormattedChapterNumber(context, readerData, discordIncognito)
                val (startTime, _) = getTimestamps(readerData)

                withIOContext {
                    val rpcExternalAsset = getRPCExternalAsset()
                    val mangaThumbnail =
                        getDiscordThumbnail(rpcExternalAsset, readerData.thumbnailUrl, discordIncognito)

                    discordScope.launchIO {
                        setScreen(
                            context = context,
                            discordScreen = DiscordScreen.MANGA,
                            readerData = readerData.copy(
                                mangaTitle = mangaTitle,
                                chapterNumber = chapterNumber,
                                thumbnailUrl = mangaThumbnail,
                                startTimestamp = startTime,
                            ),
                            // KMK -->
                            update = update,
                            // KMK <--
                        )
                    }
                }
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Error setting reader activity: ${e.message}")
            }
        }

        // Helper functions
        private suspend fun getCategories(id: Long): List<String> =
            Injekt.get<GetCategories>()
                .await(id)
                .map { it.id.toString() }
                .ifEmpty { listOf(UNCATEGORIZED_ID.toString()) }

        private fun isIncognito(categories: List<String>, incognitoMode: Boolean): Boolean {
            val discordIncognitoMode = connectionsPreferences.discordRPCIncognito.get()
            val incognitoCategories = connectionsPreferences.discordRPCIncognitoCategories.get()
            val incognitoCategory = categories.fastAny { it in incognitoCategories }
            return discordIncognitoMode || incognitoMode || incognitoCategory
        }

        private fun getFormattedChapterNumber(context: Context, readerData: ReaderData, discordIncognito: Boolean): String? {
            if (discordIncognito) return null

            val chapterNumber = readerData.chapterNumber ?: return null
            val chapterNumberDouble = chapterNumber.toDoubleOrNull()
            val useChapterTitles = connectionsPreferences.useChapterTitles.get()

            return when {
                useChapterTitles || chapterNumberDouble == null -> chapterNumber
                ceil(chapterNumberDouble) == floor(chapterNumberDouble) -> {
                    context.stringResource(MR.strings.notification_chapters_single, "${chapterNumberDouble.toInt()}")
                }
                else -> context.stringResource(MR.strings.notification_chapters_single, chapterNumber)
            }
        }

        private fun getTimestamps(readerData: ReaderData): Pair<Long?, Long?> =
            Pair(
                readerData.startTimestamp ?: System.currentTimeMillis(),
                null,
            )

        private fun getRPCExternalAsset(): RPCExternalAsset {
            val connectionsManager: ConnectionsManager by injectLazy()
            val networkService: NetworkHelper by injectLazy()

            return RPCExternalAsset(
                applicationId = RICH_PRESENCE_APPLICATION_ID,
                token = connectionsPreferences.connectionsToken(connectionsManager.discord).get(),
                client = networkService.client,
                json = json,
            )
        }

        // KMK -->
        private val thumbnails = DiscordThumbnailCache(discordScope, THUMBNAIL_CACHE_SIZE)
        // KMK <--

        private suspend fun getDiscordThumbnail(
            rpcExternalAsset: RPCExternalAsset,
            thumbnailUrl: String?,
            incognito: Boolean,
        ): String? {
            if (incognito || thumbnailUrl == null) return null

            // KMK -->
            return thumbnails.get(thumbnailUrl) { requestDiscordThumbnail(rpcExternalAsset, thumbnailUrl) }
        }

        private suspend fun requestDiscordThumbnail(
            rpcExternalAsset: RPCExternalAsset,
            thumbnailUrl: String,
        ): String? {
            // KMK <--
            return try {
                rpcExternalAsset.getDiscordUri(thumbnailUrl)
                    ?.takeIf { !it.contains("external/Not Found") }
                    ?.let {
                        it.substringAfter("\"id\": \"")
                            .substringBefore("\"}")
                            .split(EXTERNAL_PREFIX)
                            .getOrNull(1)
                            ?.let { id -> "$EXTERNAL_PREFIX$id" }
                    }
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Error getting Discord URI: ${e.message}")
                null
            }
        }
    }
}
// <-- AM (DISCORD)
