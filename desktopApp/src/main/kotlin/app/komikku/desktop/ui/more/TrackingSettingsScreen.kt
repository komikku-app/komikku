package app.komikku.desktop.ui.more

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.komikku.desktop.platform.DesktopBrowser
import app.komikku.desktop.track.DesktopTrackerAccount
import app.komikku.desktop.track.DesktopTrackerLogin
import app.komikku.desktop.track.OAuthLogin
import app.komikku.desktop.track.OAuthRedirectInbox
import app.komikku.desktop.track.RedirectCheck
import app.komikku.desktop.track.TrackerLoginMethod
import app.komikku.desktop.ui.browse.BrowseScaffold
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.mdlist.MdList
import eu.kanade.tachiyomi.util.system.toast
import exh.log.xLogW
import exh.pref.DelegateSourcePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.core.common.i18n.stringResource as contextString

/**
 * Desktop tracking settings (Android `SettingsTrackingScreen`): log in / out of each tracker with the
 * desktop login method ([DesktopTrackerLogin]), and the tracking behaviour preferences.
 */
class TrackingSettingsScreenModel(
    val trackerManager: TrackerManager = Injekt.get(),
    val trackPreferences: TrackPreferences = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val sourcePreferences: SourcePreferences = Injekt.get(),
    private val delegateSourcePreferences: DelegateSourcePreferences = Injekt.get(),
    private val app: Application = Injekt.get(),
    private val openBrowser: (String) -> Unit = { DesktopBrowser.open(it) },
    /** How a finished login that needs no confirmation shows its account (a toast; tests collect it). */
    private val showMessage: (String) -> Unit = { app.toast(it) },
    /** The account a finished login shows ([DesktopTrackerAccount]); throws when it cannot be read. */
    private val account: suspend (Tracker) -> DesktopTrackerAccount.Account = { DesktopTrackerAccount.account(it) },
) : StateScreenModel<TrackingSettingsScreenModel.State>(State()) {

    /** The redirect the open OAuth dialog waits for ([OAuthRedirectInbox]); closed with the dialog. */
    private var redirectWait: AutoCloseable? = null
    private val redirectLock = Any()

    /** The login whose dialog already brought the window up for an unusable redirect (once per login; under [redirectLock]). */
    private var raisedFor: OAuthLogin? = null

    /**
     * The tracker of a login whose account the user has to confirm (ANSWER 020), from the moment it starts until they
     * confirm it; anything else that ends it (Cancel while it runs, leaving the screen) logs that tracker out again.
     */
    @Volatile
    private var awaitingConfirmation: Tracker? = null

    /** The running login: Cancel stops it, so it cannot log in afterwards or close a later login's dialog and wait. */
    @Volatile
    private var loginJob: Job? = null

    /**
     * The latest login of each tracker (by id; under its own lock). A new login of a tracker waits until the one before
     * it ended, so a cancelled login that still stores its credentials and logs them out again cannot touch it
     * (REVIEW_STEP_ACCOUNT_CONFIRM.md F3).
     */
    private val latestLogins = mutableMapOf<Long, Job>()

    @Immutable
    data class State(
        val loggedIn: Set<Long> = emptySet(),
        val dialog: Dialog? = null,
        val busy: Boolean = false,
        val error: String? = null,
        /** Trackers whose source is missing ([DesktopTrackerLogin.sourceAvailable]); kept current with the sources. */
        val needsSource: Set<Long> = emptySet(),
        val availabilityKnown: Boolean = false,
    )

    sealed interface Dialog {
        val tracker: Tracker

        data class Credentials(override val tracker: Tracker) : Dialog
        /**
         * [login] holds the page of this login, built once, and its `state`: "Open the login page" reopens it, since a
         * new authorization URL stores a new PKCE verifier and `state`, and a redirect from the first page would then
         * fail (REVIEW_A4.md 3.4).
         */
        data class OAuthPaste(override val tracker: Tracker, val login: OAuthLogin) : Dialog {
            val method: TrackerLoginMethod.OAuthPaste get() = login.method
            val authUrl: String get() = login.authUrl
        }
        data class Logout(override val tracker: Tracker) : Dialog

        /**
         * A login of a tracker without PKCE finished without this login's `state` (pasted, ANSWER 020): shows the
         * [account] (`null` when it could not be read) and stays until the user confirms it or logs out.
         */
        data class ConfirmAccount(override val tracker: Tracker, val account: DesktopTrackerAccount.Account?) : Dialog
    }

    init {
        screenModelScope.launch {
            trackerManager.loggedInTrackersFlow().collectLatest { trackers ->
                mutableState.update { it.copy(loggedIn = trackers.mapTo(mutableSetOf()) { tracker -> tracker.id }) }
            }
        }
        // Desktop sources load asynchronously, and MangaDex's availability also follows the language / source toggles
        screenModelScope.launch {
            combine(
                sourceManager.sources,
                sourcePreferences.enabledLanguages.changes(),
                sourcePreferences.disabledSources.changes(),
                delegateSourcePreferences.delegateSources.changes(),
            ) { _, _, _, _ -> }
                .collectLatest {
                    val missing = withIOContext {
                        trackerManager.trackers
                            .filterNot { DesktopTrackerLogin.sourceAvailable(it, sourceManager, sourcePreferences) }
                            .mapTo(mutableSetOf()) { it.id }
                    }
                    mutableState.update { it.copy(needsSource = missing, availabilityKnown = true) }
                }
        }
    }

    private fun needsSourceMessage(tracker: Tracker) =
        app.contextString(if (tracker is MdList) KMR.strings.desktop_mdlist_needs_source else KMR.strings.desktop_tracker_needs_source)

    fun startLogin(tracker: Tracker) {
        // Checked before the browser step: an authorization for MDList would be wasted without a MangaDex source
        if (tracker is MdList && !DesktopTrackerLogin.sourceAvailable(tracker, sourceManager, sourcePreferences)) {
            mutableState.update { it.copy(error = needsSourceMessage(tracker)) }
            return
        }
        when (val method = DesktopTrackerLogin.method(tracker)) {
            TrackerLoginMethod.Credentials -> mutableState.update { it.copy(dialog = Dialog.Credentials(tracker), error = null) }
            is TrackerLoginMethod.OAuthPaste -> startOAuthLogin(tracker, method)
            TrackerLoginMethod.Enhanced -> (tracker as EnhancedTracker).loginNoop()
            TrackerLoginMethod.Unsupported -> {}
        }
    }

    /**
     * Opens the authorize page of a new login of [method] and the dialog, which logs in with the redirect the OS hands
     * the app while it is open (only then: a redirect without a login of this app in progress is ignored) or with a
     * pasted one ([DesktopTrackerLogin.checkRedirect]). A received redirect it cannot use leaves it waiting and says
     * why in the dialog: no `state` sent back (paste the address instead), no code (the service refused), or another
     * login's `state` (ignored as possibly forged).
     */
    internal fun startOAuthLogin(tracker: Tracker, method: TrackerLoginMethod.OAuthPaste) {
        val login = DesktopTrackerLogin.newLogin(method)
        redirectWait?.close()
        redirectWait = OAuthRedirectInbox.await(method.scheme, method.host) { redirect ->
            // Redirects may come on two threads at once (the OS's open-URL event, another start): one login at a time
            synchronized(redirectLock) {
                val waiting = state.value.let { !it.busy && (it.dialog as? Dialog.OAuthPaste)?.login === login }
                if (waiting) receiveRedirect(tracker, login, redirect) else OAuthRedirectInbox.Receipt.Ignored
            }
        }
        mutableState.update { it.copy(dialog = Dialog.OAuthPaste(tracker, login), error = null) }
        openBrowser(login.authUrl)
    }

    /**
     * A redirect the OS handed the app while [login]'s dialog waits; the `state` is checked before the code / token is
     * used. The messages are fixed texts: nothing of the received address is shown.
     */
    private fun receiveRedirect(tracker: Tracker, login: OAuthLogin, redirect: String): OAuthRedirectInbox.Receipt {
        val message = when (val check = DesktopTrackerLogin.checkRedirect(login, redirect, pasted = false)) {
            is RedirectCheck.Credential -> {
                loginWithCredential(tracker, check.value, needsConfirmation(login.method, check))
                return OAuthRedirectInbox.Receipt.LoggingIn
            }
            RedirectCheck.OtherTracker -> return OAuthRedirectInbox.Receipt.Ignored
            // Not this login's (often an earlier login page, possibly forged): noted, but it does not bring the window up
            RedirectCheck.WrongState -> {
                mutableState.update { it.copy(error = app.contextString(KMR.strings.desktop_tracker_redirect_wrong_state, tracker.name)) }
                return OAuthRedirectInbox.Receipt.Noted
            }
            RedirectCheck.MissingState ->
                app.contextString(KMR.strings.desktop_tracker_redirect_no_state, tracker.name, login.method.scheme)
            RedirectCheck.NoCredential -> app.contextString(KMR.strings.desktop_tracker_redirect_no_code, tracker.name)
        }
        mutableState.update { it.copy(error = message) }
        // Anyone can send an address without a state or a code, so the window comes up once per login at most
        if (raisedFor === login) return OAuthRedirectInbox.Receipt.Noted
        raisedFor = login
        return OAuthRedirectInbox.Receipt.Explained
    }

    private fun stopWaitingForRedirect() {
        redirectWait?.close()
        redirectWait = null
    }

    /**
     * ANSWER 020: a credential taken without this login's `state` (a pasted code, a pasted address without one, a method
     * without one) is bound to this login only by PKCE; without it, anyone's code or token would do, so the account is
     * to be confirmed.
     */
    private fun needsConfirmation(method: TrackerLoginMethod.OAuthPaste, credential: RedirectCheck.Credential) =
        !method.boundByPkce && !credential.stateMatched

    fun loginWithCredentials(tracker: Tracker, username: String, password: String) = login(tracker) {
        tracker.login(username, password)
        tracker.isLoggedIn
    }

    /**
     * Logs in with [pasted], what the user pasted into the open dialog of [method]: an address with that login's
     * `state`, or without any `state` (a service that does not send it back), or a bare code / token; an address with
     * another login's `state` is refused ([DesktopTrackerLogin.checkRedirect]). Ignored while a login runs.
     */
    fun loginWithRedirect(tracker: Tracker, method: TrackerLoginMethod.OAuthPaste, pasted: String, invalidMessage: String) {
        if (tracker is MdList && !DesktopTrackerLogin.sourceAvailable(tracker, sourceManager, sourcePreferences)) {
            mutableState.update { it.copy(error = needsSourceMessage(tracker)) }
            return
        }
        // Like a received redirect: under the redirect lock and only while no login runs, so a paste and a redirect at
        // the same moment start one login (REVIEW_REDIRECT.md re-review R3)
        synchronized(redirectLock) {
            if (state.value.busy) return
            val login = (state.value.dialog as? Dialog.OAuthPaste)?.login?.takeIf { it.method == method }
            val credential = login?.let { DesktopTrackerLogin.checkRedirect(it, pasted, pasted = true) } as? RedirectCheck.Credential
            if (credential == null) {
                mutableState.update { it.copy(error = invalidMessage) }
                return
            }
            loginWithCredential(tracker, credential.value, needsConfirmation(method, credential))
        }
    }

    private fun loginWithCredential(tracker: Tracker, credential: String, needsConfirmation: Boolean) {
        // MDList: MangaDexLoginHelper.login (Android code) logs the cause and returns false; an authorization code works
        // once, so the message says to start again from the browser step
        val failed = if (tracker is MdList) KMR.strings.desktop_mdlist_login_failed else KMR.strings.login_failed
        login(tracker, failed, needsConfirmation) { DesktopTrackerLogin.loginWithCredential(tracker, credential) }
    }

    /**
     * Runs the login [block] of [tracker]. When it succeeds, the account name is read and shown (ANSWER 020): in a
     * message as the dialog closes, or, when [needsConfirmation], in a dialog that stays until the user confirms the
     * account or logs out. A name that cannot be read is said so, and is never taken as a confirmation.
     */
    private fun login(
        tracker: Tracker,
        failed: StringResource = KMR.strings.login_failed,
        needsConfirmation: Boolean = false,
        block: suspend () -> Boolean,
    ) {
        mutableState.update { it.copy(busy = true, error = null) }
        if (needsConfirmation) {
            awaitingConfirmation = tracker
            // Before the login stores anything: nothing syncs to this account until the user confirms it
            trackerManager.holdUntilConfirmed(tracker.id)
        }
        val job = synchronized(latestLogins) {
            val previous = latestLogins[tracker.id]
            screenModelScope.launch(start = CoroutineStart.LAZY) { runLogin(tracker, previous, failed, needsConfirmation, block) }
                .also { latestLogins[tracker.id] = it }
        }
        loginJob = job
        job.start()
    }

    private suspend fun runLogin(
        tracker: Tracker,
        previous: Job?,
        failed: StringResource,
        needsConfirmation: Boolean,
        block: suspend () -> Boolean,
    ) {
        val self = currentCoroutineContext().job
        val error = try {
            // An earlier login of this tracker that was cancelled may still store its credentials and log them out again
            previous?.join()
            // A login that ends without an exception but still logged out
            if (withIOContext { block() }) null else app.contextString(failed)
        } catch (e: CancellationException) {
            if (needsConfirmation) logOutCancelled(tracker, previous)
            throw e
        } catch (e: Exception) {
            e.message?.takeIf { it.isNotBlank() } ?: app.contextString(MR.strings.unknown_error)
        }
        val latest = synchronized(latestLogins) { latestLogins[tracker.id] === self }
        if (error != null) {
            if (needsConfirmation) {
                if (awaitingConfirmation === tracker) awaitingConfirmation = null
                if (latest) trackerManager.release(tracker.id)
            }
            mutableState.update { it.copy(busy = false, error = error) }
            return
        }
        // REVIEW_STEP_ACCOUNT_CONFIRM.md F4: a login bound to this app ends a hold that escaped the dialog's exits
        if (!needsConfirmation && latest) trackerManager.release(tracker.id)
        stopWaitingForRedirect()
        val account = try {
            withIOContext { account(tracker) }
        } catch (e: CancellationException) {
            if (needsConfirmation) logOutCancelled(tracker, previous)
            throw e
        } catch (e: Exception) {
            xLogW("Tracker login: could not read the account of ${tracker.name}", e)
            null
        }
        if (needsConfirmation) {
            mutableState.update { it.copy(busy = false, error = null, dialog = Dialog.ConfirmAccount(tracker, account)) }
        } else {
            mutableState.update { it.copy(busy = false, error = null, dialog = null) }
            showMessage(accountText(tracker, account))
        }
    }

    /**
     * Cancel stopped a login to be confirmed, which may have stored its credentials after Cancel logged it out
     * ([dropUnconfirmed]): logged out again. A newer login of the tracker waits for this one to end before it logs in,
     * so this never logs it out; and this one first waits for the login before it, for the same reason.
     */
    private suspend fun logOutCancelled(tracker: Tracker, previous: Job?) {
        withContext(NonCancellable) { previous?.join() }
        tracker.logout()
    }

    /**
     * "Logged in to … as …" for [account], `null` when it could not be read. A service that gives only the account's
     * number has it said in words ("account number 12345", ANSWER 022), never a bare number.
     */
    internal fun accountText(tracker: Tracker, account: DesktopTrackerAccount.Account?): String = if (account != null) {
        val name = account.name ?: app.contextString(KMR.strings.desktop_tracker_account_number, account.number.orEmpty())
        app.contextString(KMR.strings.desktop_tracker_logged_in_as, tracker.name, name)
    } else {
        app.contextString(KMR.strings.desktop_tracker_logged_in_no_name, tracker.name)
    }

    /**
     * The lines under the account name in the confirmation: the user name and account number the service gave, so that
     * look-alike names can be told apart (REVIEW_STEP_ACCOUNT_CONFIRM.md F5). None when the number is already the name.
     */
    internal fun accountDetails(account: DesktopTrackerAccount.Account?): List<String> {
        if (account?.name == null) return emptyList()
        return listOfNotNull(
            account.username?.let { app.contextString(KMR.strings.desktop_tracker_account_username, it) },
            account.number?.let { app.contextString(KMR.strings.desktop_tracker_account_number_detail, it) },
        )
    }

    /**
     * "This is my account" in [Dialog.ConfirmAccount]. Ignored once "Not you? Log out" was pressed (both can land in
     * one frame, before the buttons are disabled: REVIEW_STEP_ACCOUNT_CONFIRM.md F2).
     */
    fun confirmAccount() {
        synchronized(redirectLock) {
            val dialog = state.value.dialog as? Dialog.ConfirmAccount ?: return
            if (state.value.busy || awaitingConfirmation !== dialog.tracker) return
            awaitingConfirmation = null
            trackerManager.release(dialog.tracker.id)
            mutableState.update { it.copy(dialog = null, error = null) }
        }
    }

    /**
     * "Not you? Log out" in [Dialog.ConfirmAccount]: logged out at once, before the dialog closes ([dismiss] →
     * [dropUnconfirmed]), so a "This is my account" right after it finds nothing to confirm.
     */
    fun rejectAccount() {
        synchronized(redirectLock) {
            val dialog = state.value.dialog as? Dialog.ConfirmAccount ?: return
            if (state.value.busy) return
            if (awaitingConfirmation === dialog.tracker) dismiss() else logout(dialog.tracker)
        }
    }

    /**
     * Logs out a tracker whose account was never confirmed: a local preference write, since none of them is MDList (it
     * has PKCE), so no session to revoke. Its hold ends when its login has ended: a login still running may still store
     * its credentials, and logs them out again before it ends ([logOutCancelled], REVIEW_STEP_ACCOUNT_CONFIRM.md F3).
     */
    private fun dropUnconfirmed() {
        val tracker = awaitingConfirmation ?: return
        awaitingConfirmation = null
        xLogW("Tracker login: ${tracker.name}'s account was not confirmed, logging out")
        tracker.logout()
        val job = synchronized(latestLogins) { latestLogins[tracker.id] }
        if (job == null) {
            trackerManager.release(tracker.id)
        } else {
            // Runs at once when the login has already ended
            job.invokeOnCompletion {
                // A newer login of the tracker holds or releases it itself
                if (synchronized(latestLogins) { latestLogins[tracker.id] === job }) trackerManager.release(tracker.id)
            }
        }
    }

    fun askLogout(tracker: Tracker) = mutableState.update { it.copy(dialog = Dialog.Logout(tracker)) }

    fun logout(tracker: Tracker) {
        mutableState.update { it.copy(busy = true) }
        screenModelScope.launch {
            try {
                withIOContext { DesktopTrackerLogin.logout(tracker, sourceManager, sourcePreferences) }
            } finally {
                if (awaitingConfirmation === tracker) {
                    awaitingConfirmation = null
                    trackerManager.release(tracker.id)
                }
                dismiss()
            }
        }
    }

    /**
     * Cancel: stops the running login, if any, closes the dialog and its wait for a redirect. A login that was to be
     * confirmed is logged out again (it may have stored its credentials before it was stopped).
     */
    fun dismiss() {
        synchronized(redirectLock) {
            loginJob?.cancel()
            loginJob = null
            stopWaitingForRedirect()
            dropUnconfirmed()
            mutableState.update { it.copy(dialog = null, error = null, busy = false) }
        }
    }

    override fun onDispose() {
        stopWaitingForRedirect()
        synchronized(redirectLock) { dropUnconfirmed() }
        super.onDispose()
    }
}

class TrackingSettingsScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val model = rememberScreenModel { TrackingSettingsScreenModel() }
        val state by model.state.collectAsState()
        val autoUpdate by model.trackPreferences.autoUpdateTrack.collectAsState()
        val onMarkRead by model.trackPreferences.autoUpdateTrackOnMarkRead.collectAsState()

        BrowseScaffold(title = stringResource(MR.strings.pref_category_tracking), onBack = navigator::pop) {
            LazyColumn(Modifier.fillMaxSize().testTag("tracking-settings"), contentPadding = PaddingValues(vertical = 8.dp)) {
                item {
                    SwitchRow(
                        icon = null,
                        title = stringResource(MR.strings.pref_auto_update_manga_sync),
                        subtitle = null,
                        checked = autoUpdate,
                        tag = "tracking-auto-update",
                        onChange = { model.trackPreferences.autoUpdateTrack.set(it) },
                    )
                }
                item {
                    EnumRow(
                        title = stringResource(MR.strings.pref_auto_update_manga_on_mark_read),
                        value = onMarkRead,
                        values = AutoTrackState.entries,
                        label = { stringResource(it.titleRes) },
                        onChange = { model.trackPreferences.autoUpdateTrackOnMarkRead.set(it) },
                    )
                }
                items(model.trackerManager.trackers, key = { it.id }) { tracker ->
                    TrackerLoginRow(tracker, tracker.id in state.loggedIn, state, model)
                }
            }
        }

        when (val dialog = state.dialog) {
            is TrackingSettingsScreenModel.Dialog.Credentials -> CredentialsDialog(dialog.tracker, state, model)
            is TrackingSettingsScreenModel.Dialog.OAuthPaste -> OAuthPasteDialog(dialog, state, model)
            is TrackingSettingsScreenModel.Dialog.ConfirmAccount -> ConfirmAccountDialog(dialog, state, model)
            is TrackingSettingsScreenModel.Dialog.Logout -> AlertDialog(
                onDismissRequest = model::dismiss,
                title = { Text(stringResource(MR.strings.logout_title, dialog.tracker.name)) },
                confirmButton = {
                    TextButton(onClick = { model.logout(dialog.tracker) }, modifier = Modifier.testTag("tracker-logout-confirm")) {
                        Text(stringResource(MR.strings.logout))
                    }
                },
                dismissButton = { TextButton(onClick = model::dismiss) { Text(stringResource(MR.strings.action_cancel)) } },
            )
            null -> {}
        }
    }
}

@Composable
private fun TrackerLoginRow(
    tracker: Tracker,
    loggedIn: Boolean,
    state: TrackingSettingsScreenModel.State,
    model: TrackingSettingsScreenModel,
) {
    val method = DesktopTrackerLogin.method(tracker)
    // Enhanced trackers and MDList need a source; until the first check finished they are not offered
    val needsSourceCheck = method == TrackerLoginMethod.Enhanced || tracker is MdList
    val hasSource = !needsSourceCheck || (state.availabilityKnown && tracker.id !in state.needsSource)
    val available = when (method) {
        TrackerLoginMethod.Unsupported -> false
        else -> loggedIn || hasSource
    }
    // ANSWER 022: like Android's row (TrackingPreferenceWidget), a logged-in tracker shows its name and a check, no
    // account subtitle (the stored user name is a numeric id for several trackers); the account is shown at login
    val subtitle = when {
        loggedIn -> null
        method == TrackerLoginMethod.Unsupported -> stringResource(KMR.strings.desktop_tracker_not_available)
        !available && tracker is MdList -> stringResource(KMR.strings.desktop_mdlist_needs_source)
        !available -> stringResource(KMR.strings.desktop_tracker_needs_source)
        method == TrackerLoginMethod.Enhanced -> stringResource(MR.strings.enhanced_services)
        else -> null
    }
    ListItem(
        modifier = Modifier.testTag("tracker-login-row-${tracker.id}"),
        headlineContent = { Text(tracker.name) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = {
            if (loggedIn) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Done,
                        contentDescription = stringResource(MR.strings.login_success),
                        tint = Color(0xFF4CAF50),
                        modifier = Modifier.testTag("tracker-logged-in-${tracker.id}"),
                    )
                    OutlinedButton(onClick = { model.askLogout(tracker) }, modifier = Modifier.testTag("tracker-logout-${tracker.id}")) {
                        Text(stringResource(MR.strings.logout))
                    }
                }
            } else {
                OutlinedButton(onClick = { model.startLogin(tracker) }, enabled = available, modifier = Modifier.testTag("tracker-login-${tracker.id}")) {
                    Text(stringResource(MR.strings.login))
                }
            }
        },
    )
}

@Composable
private fun CredentialsDialog(tracker: Tracker, state: TrackingSettingsScreenModel.State, model: TrackingSettingsScreenModel) {
    // State-based fields and a secure password field, as master's SettingsTrackingScreen (fe08057440); Kitsu logs in
    // with an email, as master labels it, Enter in the user name field moves to the password (ImeAction.Next) and
    // Done does not log in (master sets no onKeyboardAction).
    val usernameLabel = if (tracker.id == TrackerManager.KITSU) MR.strings.email else MR.strings.username
    val username = rememberTextFieldState()
    val password = rememberTextFieldState()
    AlertDialog(
        onDismissRequest = model::dismiss,
        modifier = Modifier.testTag("tracker-credentials"),
        title = { Text(tracker.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    state = username,
                    label = { Text(stringResource(usernameLabel)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().testTag("tracker-username"),
                )
                OutlinedSecureTextField(
                    state = password,
                    label = { Text(stringResource(MR.strings.password)) },
                    textObfuscationMode = TextObfuscationMode.Hidden,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth().testTag("tracker-password"),
                )
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { model.loginWithCredentials(tracker, username.text.toString(), password.text.toString()) },
                enabled = !state.busy && username.text.isNotBlank() && password.text.isNotBlank(),
                modifier = Modifier.testTag("tracker-login-confirm"),
            ) { Text(stringResource(MR.strings.login)) }
        },
        dismissButton = { TextButton(onClick = model::dismiss) { Text(stringResource(MR.strings.action_cancel)) } },
    )
}

@Composable
private fun OAuthPasteDialog(
    dialog: TrackingSettingsScreenModel.Dialog.OAuthPaste,
    state: TrackingSettingsScreenModel.State,
    model: TrackingSettingsScreenModel,
) {
    var pasted by remember { mutableStateOf("") }
    val invalid = stringResource(KMR.strings.desktop_tracker_redirect_invalid, dialog.tracker.name)
    AlertDialog(
        onDismissRequest = model::dismiss,
        modifier = Modifier.testTag("tracker-oauth"),
        title = { Text(dialog.tracker.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(KMR.strings.desktop_tracker_paste_redirect))
                TextButton(onClick = { DesktopBrowser.open(dialog.authUrl) }, modifier = Modifier.testTag("tracker-open-login")) {
                    Text(stringResource(KMR.strings.desktop_tracker_open_login))
                }
                OutlinedTextField(
                    value = pasted,
                    onValueChange = { pasted = it },
                    label = { Text(stringResource(KMR.strings.desktop_tracker_redirect_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("tracker-redirect"),
                )
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { model.loginWithRedirect(dialog.tracker, dialog.method, pasted, invalid) },
                enabled = !state.busy && pasted.isNotBlank(),
                modifier = Modifier.testTag("tracker-login-confirm"),
            ) { Text(stringResource(MR.strings.login)) }
        },
        dismissButton = { TextButton(onClick = model::dismiss) { Text(stringResource(MR.strings.action_cancel)) } },
    )
}

/** ANSWER 020: the account a pasted login of a tracker without PKCE logged in to; only the two buttons close it. */
@Composable
private fun ConfirmAccountDialog(
    dialog: TrackingSettingsScreenModel.Dialog.ConfirmAccount,
    state: TrackingSettingsScreenModel.State,
    model: TrackingSettingsScreenModel,
) {
    AlertDialog(
        onDismissRequest = {},
        modifier = Modifier.testTag("tracker-confirm-account"),
        title = { Text(dialog.tracker.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(model.accountText(dialog.tracker, dialog.account), style = MaterialTheme.typography.titleMedium)
                model.accountDetails(dialog.account).forEach { Text(it, modifier = Modifier.testTag("tracker-account-detail")) }
                Text(stringResource(KMR.strings.desktop_tracker_confirm_account, dialog.tracker.name))
            }
        },
        confirmButton = {
            TextButton(onClick = model::confirmAccount, enabled = !state.busy, modifier = Modifier.testTag("tracker-confirm-yes")) {
                Text(stringResource(KMR.strings.desktop_tracker_confirm_yes))
            }
        },
        dismissButton = {
            TextButton(onClick = model::rejectAccount, enabled = !state.busy, modifier = Modifier.testTag("tracker-not-you")) {
                Text(stringResource(KMR.strings.desktop_tracker_not_you_logout))
            }
        },
    )
}

@Composable
fun <T> EnumRow(title: String, value: T, values: List<T>, label: @Composable (T) -> String, onChange: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.testTag("enum-$title"),
        headlineContent = { Text(title) },
        trailingContent = {
            Box {
                OutlinedButton(onClick = { expanded = true }) { Text(label(value)) }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    values.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(label(option)) },
                            onClick = {
                                expanded = false
                                onChange(option)
                            },
                        )
                    }
                }
            }
        },
    )
}
