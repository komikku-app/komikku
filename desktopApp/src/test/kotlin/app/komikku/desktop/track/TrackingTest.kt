package app.komikku.desktop.track

import android.app.Application
import app.komikku.desktop.backup.DesktopBackupService
import app.komikku.desktop.compat.DesktopLog
import app.komikku.desktop.di.DesktopInjekt
import app.komikku.desktop.instance.DesktopSingleInstance
import app.komikku.desktop.instance.InstancePortFile
import app.komikku.desktop.instance.InstanceSignal
import app.komikku.desktop.reader.FakeHttpSource
import app.komikku.desktop.reader.TestLibrary
import app.komikku.desktop.ui.browse.FixedSourceManager
import app.komikku.desktop.ui.manga.TrackingScreenModel
import app.komikku.desktop.ui.more.TrackingSettingsScreenModel
import app.komikku.shared.reader.ReaderTrackerHook
import eu.kanade.domain.track.interactor.RefreshTracks
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.domain.track.service.DelayedTrackingUpdateJob
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.AnilistApi
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeListApi
import eu.kanade.tachiyomi.data.track.myanimelist.dto.MALOAuth
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestMethodOrder
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.interactor.DeleteTrack
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * 8.3: the borrowed trackers / track interactors on desktop with an in-test tracker: credentials login,
 * search + bind (`AddTracks`, local read progress pushed), the reader hook (`TrackChapter`, honouring
 * "update progress after reading"), failure → persisted delayed store → retry job, delete, and the
 * backup validator's missing-tracker report. Also: the real OAuth authorize URLs build on desktop.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class TrackingTest {

    private lateinit var app: Application
    private lateinit var dir: File
    private val tracker = FakeTracker()
    private val enhanced = FakeEnhancedTracker()

    /** An OAuth-like tracker without PKCE that the borrowed interactors find (ANSWER 020's held sync, order 26). */
    private val unconfirmed = OAuthFakeTracker(id = 970L)

    /** Trackers the manager knows, for the confirmation's ordering (orders 28 to 30). */
    private val confirmLater = SlowLogoutTracker(id = 971L)
    private val gated = GatedOAuthTracker(id = 972L)
    private lateinit var manga: Manga

    @BeforeAll
    fun boot() {
        dir = File(System.getProperty("komikku.dataDir"), "tracking").apply { mkdirs() }
        app = DesktopInjekt.init(dir)
        Injekt.addSingletonFactory<SourceManager> { FixedSourceManager(listOf(FakeHttpSource("http://localhost:1"))) }
        Injekt.addSingletonFactory { TrackerManager(extraTrackers = listOf(tracker, enhanced, unconfirmed, confirmLater, gated)) }
        manga = TestLibrary.insertManga(FakeHttpSource.ID, "/manga/tracked", "Tracked manga")
        val chapters = TestLibrary.insertChapters(manga, "/chapter/1" to "Chapter 1", "/chapter/2" to "Chapter 2")
        // Chapter 1 (number 2.0 in TestLibrary's numbering: first inserted = highest) — mark the lowest read
        runBlocking {
            val lowest = chapters.minBy { it.chapterNumber }
            Injekt.get<ChapterRepository>().update(ChapterUpdate(id = lowest.id, read = true))
        }
    }

    private suspend fun track() = Injekt.get<GetTracks>().await(manga.id).singleOrNull { it.trackerId == FakeTracker.ID }

    private suspend fun awaitCondition(what: String, condition: suspend () -> Boolean) {
        try {
            withTimeout(15_000) { while (!condition()) delay(50) }
        } catch (e: Exception) {
            throw AssertionError("Timed out waiting for: $what", e)
        }
    }

    @Test
    @Order(1)
    fun `oauth authorize urls build on desktop`() {
        val myAnimeList = Injekt.get<TrackerManager>().myAnimeList
        MyAnimeListApi.authUrl(Injekt.get(), myAnimeList).toString().let {
            it shouldStartWith "https://myanimelist.net/v1/oauth2/authorize"
            it shouldContain "client_id="
            // The verifier of this login is stored for the code exchange (MAL's plain method: challenge = verifier)
            it shouldContain "code_challenge=" + Injekt.get<TrackPreferences>().trackPkceCodeVerifier(myAnimeList).get()
        }
        AnilistApi.authUrl().toString() shouldContain "response_type=token"
        DesktopTrackerLogin.method(Injekt.get<TrackerManager>().myAnimeList).let { (it as TrackerLoginMethod.OAuthPaste).host } shouldBe "myanimelist-auth"
        DesktopTrackerLogin.method(Injekt.get<TrackerManager>().kitsu) shouldBe TrackerLoginMethod.Credentials
        DesktopTrackerLogin.method(Injekt.get<TrackerManager>().komga) shouldBe TrackerLoginMethod.Enhanced
        // MDList (P4): MangaDex's OAuth with PKCE, the code goes to the enabled MangaDex source; none here, so no login
        val mdList = Injekt.get<TrackerManager>().mdList
        val mdMethod = DesktopTrackerLogin.method(mdList) as TrackerLoginMethod.OAuthPaste
        mdMethod.host shouldBe "mangadex-auth"
        mdMethod.authUrl().let {
            it shouldContain "client_id=tachiyomisy"
            it shouldContain "code_challenge_method=S256"
            // REVIEW_A4.md 3.3: the challenge is the S256 of the verifier stored for the exchange that
            // MangaDexLoginHelper sends: base64url without padding of its SHA-256 (java.util.Base64, not the compat class)
            val verifier = Injekt.get<TrackPreferences>().trackPkceCodeVerifier(mdList).get()
            verifier.isNotEmpty() shouldBe true
            val sha256 = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
            it.toHttpUrl().queryParameter("code_challenge") shouldBe Base64.getUrlEncoder().withoutPadding().encodeToString(sha256)
        }
        val mdLogin = DesktopTrackerLogin.newLogin(mdMethod)
        val mdState = mdLogin.authUrl.toHttpUrl().queryParameter("state")
        DesktopTrackerLogin.credentialFromRedirect(mdLogin, "tachiyomisy://mangadex-auth?code=abc&state=$mdState", pasted = false) shouldBe "abc"
        runBlocking { DesktopTrackerLogin.loginWithCredential(mdList, "abc") } shouldBe false
        mdList.isLoggedIn shouldBe false
        // REVIEW_REDIRECT.md 1.1: every OAuth tracker's login carries a state, and the authorize URL keeps its parameters
        val trackers = Injekt.get<TrackerManager>()
        listOf(trackers.myAnimeList, trackers.aniList, trackers.shikimori, trackers.bangumi, mdList).forEach { oauthTracker ->
            val method = DesktopTrackerLogin.method(oauthTracker) as TrackerLoginMethod.OAuthPaste
            method.usesState shouldBe true
            val url = DesktopTrackerLogin.newLogin(method).authUrl.toHttpUrl()
            url.queryParameter("state").shouldNotBeNull()
            url.queryParameter("client_id").shouldNotBeNull()
        }
        DesktopTrackerLogin.enhancedAvailable(Injekt.get<TrackerManager>().komga, Injekt.get()) shouldBe false
        // Enhanced trackers match sources by source ID (master a4e8a62831), and never a stub (extension not installed)
        val enhancedTracker = FakeEnhancedTracker()
        val accepted = FakeHttpSource("http://localhost:1")
        DesktopTrackerLogin.enhancedAvailable(enhancedTracker, FixedSourceManager(listOf(accepted))) shouldBe true
        DesktopTrackerLogin.enhancedAvailable(enhancedTracker, FixedSourceManager(emptyList())) shouldBe false
        enhancedTracker.accept(accepted) shouldBe true
        enhancedTracker.accept(StubSource(id = FakeHttpSource.ID, lang = "en", name = accepted.name)) shouldBe false
    }

    @Test
    @Order(2)
    fun `missing tracker reported before login, login with credentials`() = runBlocking<Unit> {
        tracker.isLoggedIn shouldBe false
        // A backup with a track of the (logged out) fake tracker: validator lists it
        Injekt.get<tachiyomi.domain.track.interactor.InsertTrack>().await(
            tachiyomi.domain.track.model.Track(
                id = 0, mangaId = manga.id, trackerId = FakeTracker.ID, remoteId = 99, libraryId = null, title = "x",
                lastChapterRead = 0.0, totalChapters = 0, status = 1, score = 0.0, remoteUrl = "", startDate = 0,
                finishDate = 0, private = false,
            ),
        )
        val service = Injekt.get<DesktopBackupService>()
        val file = service.create(File(dir, "tracking.tachibk"), BackupOptions())
        service.validate(file).missingTrackers shouldContain "Fake tracker"
        Injekt.get<DeleteTrack>().await(manga.id, FakeTracker.ID)

        runCatching { tracker.login("user", "wrong") }.isFailure shouldBe true
        tracker.login("user", FakeTracker.PASSWORD)
        tracker.isLoggedIn shouldBe true
        Injekt.get<TrackerManager>().loggedInTrackers().map { it.id } shouldContain FakeTracker.ID
    }

    @Test
    @Order(3)
    fun `search and bind stores the track and pushes local read progress`() = runBlocking<Unit> {
        val result = tracker.search("Tracked manga").first()
        tracker.register(result, manga.id)
        val track = track()!!
        track.remoteId shouldBe 1L
        track.title shouldBe "Tracked manga (manga)"
        // One chapter (number 1.0) was read locally before binding: AddTracks pushes it
        track.lastChapterRead shouldBe 1.0
        tracker.remote[1L]!!.lastChapterRead shouldBe 1.0
    }

    @Test
    @Order(4)
    fun `reader hook updates the tracker, honours the preference`() = runBlocking<Unit> {
        val hook = Injekt.get<ReaderTrackerHook>()
        hook.onChapterRead(manga, 2.0)
        awaitCondition("remote at chapter 2") { tracker.remote[1L]?.lastChapterRead == 2.0 }
        awaitCondition("local track at chapter 2") { track()?.lastChapterRead == 2.0 }

        Injekt.get<TrackPreferences>().autoUpdateTrack.set(false)
        hook.onChapterRead(manga, 3.0)
        delay(500)
        tracker.remote[1L]!!.lastChapterRead shouldBe 2.0
        Injekt.get<TrackPreferences>().autoUpdateTrack.set(true)
    }

    @Test
    @Order(5)
    fun `failed update goes to the delayed store and is retried`() = runBlocking<Unit> {
        val store = Injekt.get<DelayedTrackingStore>()
        DelayedTrackingUpdateJob.initialDelay = kotlin.time.Duration.INFINITE
        tracker.failUpdates = true
        Injekt.get<ReaderTrackerHook>().onChapterRead(manga, 4.0)
        awaitCondition("delayed item stored") { store.getItems().isNotEmpty() }
        store.getItems().single().lastChapterRead shouldBe 4f

        tracker.failUpdates = false
        DelayedTrackingUpdateJob.runOnce(app) shouldBe true
        store.getItems().isEmpty() shouldBe true
        tracker.remote[1L]!!.lastChapterRead shouldBe 4.0
        track()!!.lastChapterRead shouldBe 4.0
    }

    @Test
    @Order(6)
    fun `remote status and score, then delete`() = runBlocking<Unit> {
        val dbTrack = track()!!.toDbTrack()
        tracker.setRemoteStatus(dbTrack, FakeTracker.COMPLETED)
        tracker.setRemoteScore(dbTrack, "8")
        track()!!.status shouldBe FakeTracker.COMPLETED
        track()!!.score shouldBe 8.0
        tracker.remote[1L]!!.score shouldBe 8.0

        Injekt.get<DeleteTrack>().await(manga.id, FakeTracker.ID)
        track() shouldBe null
    }

    @Test
    @Order(7)
    fun `add tracking with an enhanced tracker binds its match without searching`() = runBlocking<Unit> {
        enhanced.loginNoop()
        val model = TrackingScreenModel(manga.id)
        model.startSearch(enhanced, manga.title)
        awaitCondition("enhanced track bound") {
            Injekt.get<GetTracks>().await(manga.id).any { it.trackerId == enhanced.id && it.remoteId == 77L }
        }
        model.state.value.search shouldBe null
        enhanced.searches shouldBe emptyList()
    }

    @Test
    @Order(8)
    fun `a slow search of another tracker does not land in the open search`() = runBlocking<Unit> {
        val other = FakeTracker(id = 903L, name = "Other tracker")
        val gate = CompletableDeferred<Unit>()
        tracker.beforeSearch = { if (it == "slow") gate.await() }
        try {
            val model = TrackingScreenModel(manga.id)
            model.startSearch(tracker, "slow")
            awaitCondition("slow search started") { "slow" in tracker.searches }
            model.closeSearch()
            model.startSearch(other, "fast")
            awaitCondition("fast search done") { model.state.value.search?.results != null }
            gate.complete(Unit)
            delay(300)
            val search = model.state.value.search!!
            search.tracker.id shouldBe other.id
            search.results!!.map { it.title } shouldBe listOf("fast (manga)", "fast (novel)")
        } finally {
            gate.complete(Unit)
            tracker.beforeSearch = {}
        }
    }

    @Test
    @Order(9)
    fun `a login that ends logged out shows the login failed message`() = runBlocking<Unit> {
        val silent = object : FakeTracker(id = 904L, name = "Silent tracker") {
            override suspend fun login(username: String, password: String) {}
        }
        val model = TrackingSettingsScreenModel()
        model.loginWithCredentials(silent, "user", "pass")
        awaitCondition("login finished") { !model.state.value.busy && model.state.value.error != null }
        model.state.value.error shouldBe app.stringResource(KMR.strings.login_failed)
    }

    @Test
    @Order(10)
    fun `MDList logout forgets the session the MangaDex interceptor holds in memory`() = runBlocking<Unit> {
        val mdList = Injekt.get<TrackerManager>().mdList
        // Logged in (what MangaDexLoginHelper.login stores): the interceptor holds the token in memory too
        mdList.interceptor.setAuth(MALOAuth(tokenType = "Bearer", refreshToken = "refresh", accessToken = "access", expiresIn = 3600))
        mdList.isLoggedIn shouldBe true
        val model = TrackingSettingsScreenModel()
        model.askLogout(mdList)
        model.logout(mdList)
        awaitCondition("logout finished") { model.state.value.dialog == null && !model.state.value.busy }
        mdList.isLoggedIn shouldBe false
        // A later request (or token refresh) must not send or write back the old session
        mdList.interceptor.token shouldBe null
    }

    @Test
    @Order(11)
    fun `MDList login needs an enabled MangaDex source and says so`() = runBlocking<Unit> {
        val mdList = Injekt.get<TrackerManager>().mdList
        val model = TrackingSettingsScreenModel()
        // No MangaDex source here: the row is not offered (like an enhanced tracker without its source)
        awaitCondition("availability computed") { model.state.value.availabilityKnown }
        (mdList.id in model.state.value.needsSource) shouldBe true
        (Injekt.get<TrackerManager>().myAnimeList.id in model.state.value.needsSource) shouldBe false
        // A pasted redirect without a usable source reports the reason instead of a generic failure
        val method = DesktopTrackerLogin.method(mdList) as TrackerLoginMethod.OAuthPaste
        model.loginWithRedirect(mdList, method, "tachiyomisy://mangadex-auth?code=abc", invalidMessage = "invalid")
        awaitCondition("login finished") { !model.state.value.busy && model.state.value.error != null }
        model.state.value.error shouldBe app.stringResource(KMR.strings.desktop_mdlist_needs_source)
    }

    @Test
    @Order(12)
    fun `the OAuth dialog logs in with the redirect the OS hands the app, only while it is open`() = runBlocking<Unit> {
        val oauth = OAuthFakeTracker(id = 905L)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        val opened = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = { opened += it })

        // No login in progress: a web page opening the scheme cannot log the app in
        OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}") shouldBe false
        oauth.isLoggedIn shouldBe false

        // A login that was cancelled: its state is no good for the next one
        model.startOAuthLogin(oauth, method)
        val cancelledState = opened.single().toHttpUrl().queryParameter("state")
        model.dismiss()
        opened.clear()

        model.startOAuthLogin(oauth, method)
        opened.single() shouldStartWith "https://tracker.invalid/authorize?state="
        val state = opened.single().toHttpUrl().queryParameter("state")!!
        state shouldNotBe cancelledState
        OAuthRedirectInbox.deliver("komikku://other-auth?code=${FakeTracker.PASSWORD}&state=$state") shouldBe false
        // REVIEW_REDIRECT.md 1.1: a redirect without this login's state is refused before its code is used
        OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}") shouldBe false
        OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=wrong") shouldBe false
        OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$cancelledState") shouldBe false
        delay(300)
        model.state.value.busy shouldBe false
        oauth.isLoggedIn shouldBe false
        // A code the tracker refuses: the dialog stays open with the error and keeps waiting
        OAuthRedirectInbox.deliver("komikku://fake-auth?code=wrong&state=$state") shouldBe true
        awaitCondition("refused login finished") { !model.state.value.busy && model.state.value.error != null }
        model.state.value.dialog.shouldBeInstanceOf<TrackingSettingsScreenModel.Dialog.OAuthPaste>()
        oauth.isLoggedIn shouldBe false

        OAuthRedirectInbox.deliver("KOMIKKU://Fake-Auth?code=${FakeTracker.PASSWORD}&state=$state") shouldBe true
        awaitCondition("login finished") { model.state.value.dialog == null && !model.state.value.busy }
        oauth.isLoggedIn shouldBe true
        // The login is over: the next redirect is ignored
        OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$state") shouldBe false
    }

    @Test
    @Order(13)
    fun `pasting the redirect still logs in, and a dismissed dialog stops waiting`() = runBlocking<Unit> {
        val oauth = OAuthFakeTracker(id = 906L)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        val opened = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = { opened += it })

        model.startOAuthLogin(oauth, method)
        val dismissedState = opened.last().toHttpUrl().queryParameter("state")
        model.dismiss()
        OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$dismissedState") shouldBe false
        oauth.isLoggedIn shouldBe false

        model.startOAuthLogin(oauth, method)
        val state = opened.last().toHttpUrl().queryParameter("state")
        // A pasted address with another login's state is refused (one without a state is the user's own action like a
        // bare code: order 15)
        model.loginWithRedirect(oauth, method, "komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$dismissedState", invalidMessage = "invalid")
        model.state.value.error shouldBe "invalid"
        model.state.value.busy shouldBe false
        oauth.isLoggedIn shouldBe false
        model.loginWithRedirect(oauth, method, "komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$state", invalidMessage = "invalid")
        awaitCondition("pasted login finished") { model.state.value.dialog == null && !model.state.value.busy }
        oauth.isLoggedIn shouldBe true
        OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$state") shouldBe false

        // A bare pasted code is the user's own action: taken without a state
        val bare = OAuthFakeTracker(id = 907L)
        model.startOAuthLogin(bare, method)
        model.loginWithRedirect(bare, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
        // ANSWER 020: without PKCE and without this login's state, the account is to be confirmed (order 23)
        awaitCondition("bare login finished") { model.state.value.dialog is TrackingSettingsScreenModel.Dialog.ConfirmAccount }
        model.confirmAccount()
        model.state.value.dialog shouldBe null
        bare.isLoggedIn shouldBe true
    }

    @Test
    @Order(14)
    fun `Cancel stops the running login, which then leaves the next login's dialog and wait alone`() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        val slow = object : OAuthFakeTracker(id = 908L) {
            override suspend fun login(username: String, password: String) {
                gate.await()
                super.login(username, password)
            }
        }
        val next = OAuthFakeTracker(id = 909L)
        val slowMethod = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/slow" }, "slow-auth", "code")
        val nextMethod = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/next" }, "next-auth", "code")
        val opened = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = { opened += it })
        try {
            model.startOAuthLogin(slow, slowMethod)
            val slowState = opened.last().toHttpUrl().queryParameter("state")
            OAuthRedirectInbox.deliver("komikku://slow-auth?code=${FakeTracker.PASSWORD}&state=$slowState") shouldBe true
            model.state.value.busy shouldBe true
            model.dismiss()

            model.startOAuthLogin(next, nextMethod)
            val nextState = opened.last().toHttpUrl().queryParameter("state")
            gate.complete(Unit)
            delay(500)
            // The cancelled login did not log in, nor close the new dialog or its wait
            slow.isLoggedIn shouldBe false
            (model.state.value.dialog as TrackingSettingsScreenModel.Dialog.OAuthPaste).method shouldBe nextMethod
            OAuthRedirectInbox.deliver("komikku://next-auth?code=${FakeTracker.PASSWORD}&state=$nextState") shouldBe true
            awaitCondition("next login finished") { model.state.value.dialog == null && !model.state.value.busy }
            next.isLoggedIn shouldBe true
        } finally {
            gate.complete(Unit)
            model.dismiss()
        }
    }

    @Test
    @Order(15)
    fun `a received redirect without a state says so, and pasting that address completes the login`() = runBlocking<Unit> {
        val oauth = OAuthFakeTracker(id = 910L)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        val model = TrackingSettingsScreenModel(openBrowser = {})
        var raised = 0
        OAuthRedirectInbox.onAccepted = { raised++ }
        try {
            model.startOAuthLogin(oauth, method)
            // ANSWER 019: a service that does not echo the state fails visibly, never silently
            val noState = "komikku://fake-auth?code=${FakeTracker.PASSWORD}"
            OAuthRedirectInbox.deliver(noState) shouldBe false
            model.state.value.error shouldBe app.stringResource(KMR.strings.desktop_tracker_redirect_no_state, oauth.name, "komikku")
            model.state.value.busy shouldBe false
            model.state.value.dialog.shouldBeInstanceOf<TrackingSettingsScreenModel.Dialog.OAuthPaste>()
            // The window comes up so the message is seen, but nothing logged in
            raised shouldBe 1
            // REVIEW_REDIRECT.md re-review R2: a forged address can leave the state out, so the window comes up once per
            // login at most; later ones only replace the message
            OAuthRedirectInbox.deliver(noState) shouldBe false
            OAuthRedirectInbox.deliver("komikku://fake-auth") shouldBe false
            model.state.value.error shouldBe app.stringResource(KMR.strings.desktop_tracker_redirect_no_code, oauth.name)
            raised shouldBe 1
            delay(300)
            oauth.isLoggedIn shouldBe false
            // A new login may bring the window up once again
            model.startOAuthLogin(oauth, method)
            OAuthRedirectInbox.deliver(noState) shouldBe false
            model.state.value.error shouldBe app.stringResource(KMR.strings.desktop_tracker_redirect_no_state, oauth.name, "komikku")
            raised shouldBe 2

            // What the message says to paste works: the whole address without a state (or only its code)
            model.loginWithRedirect(oauth, method, noState, invalidMessage = "invalid")
            // ANSWER 020: a pasted address without a state on a tracker without PKCE asks to confirm the account
            awaitCondition("pasted login finished") { model.state.value.dialog is TrackingSettingsScreenModel.Dialog.ConfirmAccount }
            model.confirmAccount()
            oauth.isLoggedIn shouldBe true
        } finally {
            OAuthRedirectInbox.onAccepted = null
            model.dismiss()
        }
    }

    @Test
    @Order(16)
    fun `a received redirect with another state is refused, logged without its code and noted in the dialog`() = runBlocking<Unit> {
        val oauth = OAuthFakeTracker(id = 911L)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        val opened = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = { opened += it })
        var raised = 0
        OAuthRedirectInbox.onAccepted = { raised++ }
        val lines = mutableListOf<String>()
        val previousSink = DesktopLog.sink
        DesktopLog.sink = { _, tag, message -> synchronized(lines) { lines += "$tag: $message" } }
        try {
            model.startOAuthLogin(oauth, method)
            val state = opened.single().toHttpUrl().queryParameter("state")
            OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=forged") shouldBe false
            model.state.value.error shouldBe app.stringResource(KMR.strings.desktop_tracker_redirect_wrong_state, oauth.name)
            // A possibly forged address does not bring the window up
            raised shouldBe 0
            delay(300)
            model.state.value.busy shouldBe false
            oauth.isLoggedIn shouldBe false
            synchronized(lines) {
                lines.any { "another login's state" in it } shouldBe true
                lines.none { FakeTracker.PASSWORD in it || "forged" in it } shouldBe true
            }

            // The dialog still waits for this login's own redirect
            OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$state") shouldBe true
            awaitCondition("login finished") { model.state.value.dialog == null && !model.state.value.busy }
            oauth.isLoggedIn shouldBe true
        } finally {
            DesktopLog.sink = previousSink
            OAuthRedirectInbox.onAccepted = null
            model.dismiss()
        }
    }

    @Test
    @Order(17)
    fun `a received redirect without a code says the service refused, and the dialog keeps waiting`() = runBlocking<Unit> {
        val oauth = OAuthFakeTracker(id = 912L)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        val opened = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = { opened += it })
        var raised = 0
        OAuthRedirectInbox.onAccepted = { raised++ }
        try {
            model.startOAuthLogin(oauth, method)
            val state = opened.single().toHttpUrl().queryParameter("state")
            val refused = app.stringResource(KMR.strings.desktop_tracker_redirect_no_code, oauth.name)
            OAuthRedirectInbox.deliver("komikku://fake-auth?error=access_denied&state=$state") shouldBe false
            model.state.value.error shouldBe refused
            raised shouldBe 1
            // Without a code the state does not matter: nothing can log in with it
            model.loginWithRedirect(oauth, method, "komikku://other-auth?code=x", invalidMessage = "invalid")
            model.state.value.error shouldBe "invalid"
            OAuthRedirectInbox.deliver("komikku://fake-auth?error=access_denied") shouldBe false
            model.state.value.error shouldBe refused
            // Once per login (R2)
            raised shouldBe 1
            model.state.value.busy shouldBe false
            oauth.isLoggedIn shouldBe false

            OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$state") shouldBe true
            awaitCondition("login finished") { model.state.value.dialog == null && !model.state.value.busy }
            oauth.isLoggedIn shouldBe true
        } finally {
            OAuthRedirectInbox.onAccepted = null
            model.dismiss()
        }
    }

    @Test
    @Order(18)
    fun `two redirects delivered at once from two threads log in once`() = runBlocking<Unit> {
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        val opened = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = { opened += it })
        try {
            repeat(10) { round ->
                val counting = CountingOAuthTracker(id = 920L + round)
                model.startOAuthLogin(counting, method)
                val redirect = "komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=${opened.last().toHttpUrl().queryParameter("state")}"
                val barrier = CyclicBarrier(2)
                val results = ConcurrentLinkedQueue<Boolean>()
                val threads = List(2) {
                    thread(name = "redirect $round-$it") {
                        barrier.await(5, TimeUnit.SECONDS)
                        results += OAuthRedirectInbox.deliver(redirect)
                    }
                }
                threads.forEach { it.join(10_000) }
                results.sorted() shouldBe listOf(false, true)
                awaitCondition("login $round finished") { model.state.value.dialog == null && !model.state.value.busy }
                counting.isLoggedIn shouldBe true
                counting.logins.get() shouldBe 1
            }
        } finally {
            model.dismiss()
        }
    }

    @Test
    @Order(19)
    fun `a redirect another start hands over the single-instance channel finishes the waiting login`() = runBlocking<Unit> {
        val oauth = OAuthFakeTracker(id = 913L)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        val opened = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = { opened += it })
        val dataDir = File(dir, "instance").apply { mkdirs() }
        val instance = DesktopSingleInstance.acquire(dataDir)
            .shouldBeInstanceOf<DesktopSingleInstance.Outcome.Primary>().instance
        try {
            // Main's wiring
            instance.onOpenRequest = { OAuthRedirectInbox.deliver(it) }
            model.startOAuthLogin(oauth, method)
            val redirect = "komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=${opened.single().toHttpUrl().queryParameter("state")}"

            // A request with another token is dropped before the address is looked at
            val endpoint = InstancePortFile.read(dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)).shouldNotBeNull()
            Socket().use { socket ->
                socket.connect(InetSocketAddress(InstanceSignal.loopback, endpoint.port), 2_000)
                socket.soTimeout = 5_000
                socket.getOutputStream().apply {
                    write(InstanceSignal.openRequest(InstanceSignal.newToken(), redirect))
                    flush()
                }
                socket.getInputStream().read() shouldBe -1
            }
            delay(300)
            oauth.isLoggedIn shouldBe false

            // A second start on the same data folder, as Windows / Linux start the app with the link
            DesktopSingleInstance.acquire(dataDir, openAddress = redirect) shouldBe DesktopSingleInstance.Outcome.ShownOther
            awaitCondition("login finished") { model.state.value.dialog == null && !model.state.value.busy }
            oauth.isLoggedIn shouldBe true
        } finally {
            instance.close()
            model.dismiss()
        }
    }

    @Test
    @Order(20)
    fun `a pasted code while a received redirect logs in, or at the same moment, logs in once`() = runBlocking<Unit> {
        // Bound by PKCE, so a pasted login closes like a received one: this test is about the lock (ANSWER 020: order 23)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code", boundByPkce = true)
        val opened = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = { opened += it })
        try {
            // REVIEW_REDIRECT.md re-review R3: the paste path takes the redirect lock and checks busy like a received one
            val first = CountingOAuthTracker(id = 940L)
            model.startOAuthLogin(first, method)
            val firstState = opened.last().toHttpUrl().queryParameter("state")
            OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$firstState") shouldBe true
            model.loginWithRedirect(first, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
            awaitCondition("first login finished") { model.state.value.dialog == null && !model.state.value.busy }
            first.logins.get() shouldBe 1

            repeat(10) { round ->
                val counting = CountingOAuthTracker(id = 941L + round)
                model.startOAuthLogin(counting, method)
                val redirect = "komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=${opened.last().toHttpUrl().queryParameter("state")}"
                val barrier = CyclicBarrier(2)
                val threads = listOf(
                    thread(name = "redirect $round") {
                        barrier.await(5, TimeUnit.SECONDS)
                        OAuthRedirectInbox.deliver(redirect)
                    },
                    thread(name = "paste $round") {
                        barrier.await(5, TimeUnit.SECONDS)
                        model.loginWithRedirect(counting, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
                    },
                )
                threads.forEach { it.join(10_000) }
                awaitCondition("login $round finished") { model.state.value.dialog == null && !model.state.value.busy }
                counting.isLoggedIn shouldBe true
                counting.logins.get() shouldBe 1
            }
        } finally {
            model.dismiss()
        }
    }

    private fun loggedInAs(tracker: Tracker, name: String) = app.stringResource(KMR.strings.desktop_tracker_logged_in_as, tracker.name, name)

    @Test
    @Order(21)
    fun `a login of a tracker with PKCE, or with credentials, shows the account and closes`() = runBlocking<Unit> {
        val messages = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = {}, showMessage = { messages += it })
        // ANSWER 020: every login ends by showing the account, read from the tracker after the login
        val pkce = OAuthFakeTracker(id = 960L)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code", boundByPkce = true)
        model.startOAuthLogin(pkce, method)
        model.loginWithRedirect(pkce, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
        awaitCondition("pasted login finished") { model.state.value.dialog == null && !model.state.value.busy }
        pkce.isLoggedIn shouldBe true
        messages shouldBe listOf(loggedInAs(pkce, "oauth user"))

        val credentials = FakeTracker(id = 961L, name = "Credentials tracker")
        model.loginWithCredentials(credentials, "reader", FakeTracker.PASSWORD)
        awaitCondition("credentials login finished") { messages.size == 2 }
        messages.last() shouldBe loggedInAs(credentials, "reader")
        model.state.value.dialog shouldBe null
    }

    @Test
    @Order(22)
    fun `a tracker without PKCE logged in by a redirect with its own state shows the account and closes`() = runBlocking<Unit> {
        val messages = mutableListOf<String>()
        val opened = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = { opened += it }, showMessage = { messages += it }, account = { DesktopTrackerAccount.Account("Reader One") })
        val oauth = OAuthFakeTracker(id = 962L)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        model.startOAuthLogin(oauth, method)
        val state = opened.single().toHttpUrl().queryParameter("state")
        OAuthRedirectInbox.deliver("komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$state") shouldBe true
        awaitCondition("login finished") { model.state.value.dialog == null && !model.state.value.busy }
        oauth.isLoggedIn shouldBe true
        messages shouldBe listOf(loggedInAs(oauth, "Reader One"))

        // A pasted address with this login's state is bound to it just as well
        val pasted = OAuthFakeTracker(id = 963L)
        model.startOAuthLogin(pasted, method)
        val pastedState = opened.last().toHttpUrl().queryParameter("state")
        model.loginWithRedirect(pasted, method, "komikku://fake-auth?code=${FakeTracker.PASSWORD}&state=$pastedState", invalidMessage = "invalid")
        awaitCondition("pasted login finished") { model.state.value.dialog == null && !model.state.value.busy }
        messages.last() shouldBe loggedInAs(pasted, "Reader One")
    }

    @Test
    @Order(23)
    fun `a tracker without PKCE logged in from a paste asks to confirm the account, and Not you logs out`() = runBlocking<Unit> {
        val messages = mutableListOf<String>()
        var lookupFails = false
        val model = TrackingSettingsScreenModel(
            openBrowser = {},
            showMessage = { messages += it },
            account = { if (lookupFails) throw Exception("offline") else DesktopTrackerAccount.Account("Reader One") },
        )
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")

        val confirmed = OAuthFakeTracker(id = 964L)
        model.startOAuthLogin(confirmed, method)
        model.loginWithRedirect(confirmed, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
        awaitCondition("pasted login finished") { !model.state.value.busy && model.state.value.dialog !is TrackingSettingsScreenModel.Dialog.OAuthPaste }
        val dialog = model.state.value.dialog.shouldBeInstanceOf<TrackingSettingsScreenModel.Dialog.ConfirmAccount>()
        dialog.tracker shouldBe confirmed
        dialog.account?.name shouldBe "Reader One"
        // It does not dismiss itself, and nothing else was shown
        delay(300)
        model.state.value.dialog shouldBe dialog
        messages shouldBe emptyList()
        model.confirmAccount()
        model.state.value.dialog shouldBe null
        confirmed.isLoggedIn shouldBe true

        val rejected = OAuthFakeTracker(id = 965L)
        model.startOAuthLogin(rejected, method)
        model.loginWithRedirect(rejected, method, "komikku://fake-auth?code=${FakeTracker.PASSWORD}", invalidMessage = "invalid")
        awaitCondition("pasted login finished") { model.state.value.dialog is TrackingSettingsScreenModel.Dialog.ConfirmAccount }
        model.rejectAccount()
        awaitCondition("logged out") { model.state.value.dialog == null && !rejected.isLoggedIn }

        // A failed lookup says so and is never taken as confirmed
        lookupFails = true
        val unnamed = OAuthFakeTracker(id = 966L)
        model.startOAuthLogin(unnamed, method)
        model.loginWithRedirect(unnamed, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
        awaitCondition("pasted login finished") { model.state.value.dialog is TrackingSettingsScreenModel.Dialog.ConfirmAccount }
        (model.state.value.dialog as TrackingSettingsScreenModel.Dialog.ConfirmAccount).account shouldBe null
        delay(300)
        model.state.value.dialog.shouldBeInstanceOf<TrackingSettingsScreenModel.Dialog.ConfirmAccount>()
        model.rejectAccount()
        awaitCondition("logged out") { model.state.value.dialog == null && !unnamed.isLoggedIn }

        // Leaving the screen with the question open is no confirmation either
        lookupFails = false
        val left = OAuthFakeTracker(id = 967L)
        model.startOAuthLogin(left, method)
        model.loginWithRedirect(left, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
        awaitCondition("pasted login finished") { model.state.value.dialog is TrackingSettingsScreenModel.Dialog.ConfirmAccount }
        model.onDispose()
        left.isLoggedIn shouldBe false
    }

    @Test
    @Order(24)
    fun `a failed account lookup after a bound login says so and still closes`() = runBlocking<Unit> {
        val messages = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(openBrowser = {}, showMessage = { messages += it }, account = { throw Exception("offline") })
        val pkce = OAuthFakeTracker(id = 968L)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code", boundByPkce = true)
        model.startOAuthLogin(pkce, method)
        model.loginWithRedirect(pkce, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
        awaitCondition("login finished") { messages.isNotEmpty() }
        messages shouldBe listOf(app.stringResource(KMR.strings.desktop_tracker_logged_in_no_name, pkce.name))
        model.state.value.dialog shouldBe null
        pkce.isLoggedIn shouldBe true
    }

    @Test
    @Order(25)
    fun `the account is asked from AniList, Shikimori, Bangumi and MangaUpdates, read from the others`() = runBlocking<Unit> {
        val trackers = Injekt.get<TrackerManager>()
        val server = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse.Builder().code(200).body("""{"data":{"Viewer":{"id":5893522,"name":"Ani Reader"}}}""").build())
            trackers.aniList.saveCredentials("5893522", "anilist-token")
            account(server, trackers.aniList) shouldBe DesktopTrackerAccount.Account("Ani Reader", number = "5893522")
            server.takeRequest().let {
                it.headers["Authorization"] shouldBe "Bearer anilist-token"
                it.body!!.utf8() shouldContain "Viewer"
            }

            server.enqueue(MockResponse.Builder().code(200).body("""{"id":42,"nickname":"Shiki Reader"}""").build())
            trackers.shikimori.saveCredentials("42", "shikimori-token")
            account(server, trackers.shikimori) shouldBe DesktopTrackerAccount.Account("Shiki Reader", number = "42")
            server.takeRequest().let {
                it.url.encodedPath shouldBe "/api/users/whoami"
                it.headers["Authorization"] shouldBe "Bearer shikimori-token"
                it.headers["User-Agent"]!! shouldStartWith "Komikku v"
            }

            // Bangumi (REVIEW_STEP_ACCOUNT_CONFIRM.md F1): the stored name is the user id when no user name was set, so
            // the nickname is asked, with the user name when one was set (otherwise the service gives the id there)
            trackers.bangumi.saveCredentials("873214", "bangumi-token")
            server.enqueue(MockResponse.Builder().code(200).body("""{"id":873214,"username":"bgm-reader","nickname":"Bangumi Reader"}""").build())
            account(server, trackers.bangumi) shouldBe DesktopTrackerAccount.Account("Bangumi Reader", number = "873214", username = "bgm-reader")
            server.takeRequest().let {
                it.url.encodedPath shouldBe "/v0/me"
                it.headers["Authorization"] shouldBe "Bearer bangumi-token"
                it.headers["User-Agent"]!! shouldStartWith "Komikku v"
            }
            server.enqueue(MockResponse.Builder().code(200).body("""{"id":873214,"username":"873214","nickname":"Bangumi Reader"}""").build())
            account(server, trackers.bangumi) shouldBe DesktopTrackerAccount.Account("Bangumi Reader", number = "873214")
            server.takeRequest()
            // No nickname either: the account number, which the dialog says in words (ANSWER 022)
            server.enqueue(MockResponse.Builder().code(200).body("""{"id":873214,"username":"873214","nickname":""}""").build())
            account(server, trackers.bangumi) shouldBe DesktopTrackerAccount.Account(null, number = "873214")
            server.takeRequest()

            // MangaUpdates stores the user id: its profile gives the user name
            trackers.mangaUpdates.saveCredentials("1234567", "mu-session")
            server.enqueue(MockResponse.Builder().code(200).body("""{"user_id":1234567,"username":"mu-reader"}""").build())
            account(server, trackers.mangaUpdates) shouldBe DesktopTrackerAccount.Account("mu-reader", number = "1234567")
            server.takeRequest().let {
                it.url.encodedPath shouldBe "/v1/account/profile"
                it.headers["Authorization"] shouldBe "Bearer mu-session"
            }

            // A service error is an error, never a name
            server.enqueue(MockResponse.Builder().code(500).body("").build())
            shouldThrow<Exception> { account(server, trackers.aniList) }
            server.takeRequest()

            trackers.myAnimeList.saveCredentials("mal-reader", "mal-token")
            account(server, trackers.myAnimeList) shouldBe DesktopTrackerAccount.Account("mal-reader")
            server.requestCount shouldBe 7
        } finally {
            listOf(trackers.aniList, trackers.shikimori, trackers.bangumi, trackers.mangaUpdates, trackers.myAnimeList).forEach { it.logout() }
            server.close()
        }
    }

    private suspend fun account(server: MockWebServer, tracker: Tracker) = DesktopTrackerAccount.account(
        tracker,
        OkHttpClient(),
        anilistUrl = server.url("/").toString(),
        shikimoriUrl = server.url("/api/users/whoami").toString(),
        bangumiUrl = server.url("/v0/me").toString(),
        mangaUpdatesUrl = server.url("/v1/account/profile").toString(),
    )

    @Test
    @Order(26)
    fun `nothing is synced to an account before it is confirmed`() = runBlocking<Unit> {
        val trackers = Injekt.get<TrackerManager>()
        val hook = Injekt.get<ReaderTrackerHook>()
        // A track of this tracker exists from an earlier login (or a restored backup)
        unconfirmed.login("", FakeTracker.PASSWORD)
        unconfirmed.register(unconfirmed.search("Tracked manga").first(), manga.id)
        val remoteId = Injekt.get<GetTracks>().await(manga.id).single { it.trackerId == unconfirmed.id }.remoteId
        val before = unconfirmed.remote[remoteId]!!.lastChapterRead
        unconfirmed.logout()

        val model = TrackingSettingsScreenModel(openBrowser = {}, showMessage = {})
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        val sheet = TrackingScreenModel(manga.id)
        try {
            model.startOAuthLogin(unconfirmed, method)
            model.loginWithRedirect(unconfirmed, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
            awaitCondition("pasted login finished") { model.state.value.dialog is TrackingSettingsScreenModel.Dialog.ConfirmAccount }
            unconfirmed.isLoggedIn shouldBe true
            // ANSWER 020: held until the user confirms the account: the interactors do not find it
            trackers.loggedInTrackers().map { it.id } shouldNotContain unconfirmed.id
            trackers.get(unconfirmed.id) shouldBe null
            (unconfirmed.id in model.state.value.loggedIn) shouldBe false
            hook.onChapterRead(manga, 7.0)
            delay(500)
            unconfirmed.remote[remoteId]!!.lastChapterRead shouldBe before
            Injekt.get<DelayedTrackingStore>().getItems().none { it.trackId == trackIdOf(unconfirmed) } shouldBe true
            // REVIEW_STEP_ACCOUNT_CONFIRM.md F7: RefreshTracks does not read it, the tracking sheet (the way to AddTracks)
            // does not offer it, and the delayed job keeps an item queued for it without sending it
            val localBefore = Injekt.get<GetTracks>().await(manga.id).single { it.trackerId == unconfirmed.id }.lastChapterRead
            unconfirmed.remote[remoteId]!!.lastChapterRead = 9.0
            Injekt.get<RefreshTracks>().await(manga.id)
            Injekt.get<GetTracks>().await(manga.id).single { it.trackerId == unconfirmed.id }.lastChapterRead shouldBe localBefore
            unconfirmed.remote[remoteId]!!.lastChapterRead = before
            awaitCondition("tracking sheet loaded") { sheet.state.value.items.isNotEmpty() }
            sheet.state.value.items.map { it.tracker.id } shouldNotContain unconfirmed.id
            val delayed = Injekt.get<DelayedTrackingStore>()
            delayed.add(trackIdOf(unconfirmed), 7.5)
            DelayedTrackingUpdateJob.runOnce(app) shouldBe false
            unconfirmed.remote[remoteId]!!.lastChapterRead shouldBe before
            delayed.getItems().any { it.trackId == trackIdOf(unconfirmed) } shouldBe true

            model.confirmAccount()
            trackers.get(unconfirmed.id) shouldBe unconfirmed
            awaitCondition("shown as logged in") { unconfirmed.id in model.state.value.loggedIn }
            awaitCondition("offered in the tracking sheet") { unconfirmed.id in sheet.state.value.items.map { it.tracker.id } }
            DelayedTrackingUpdateJob.runOnce(app) shouldBe true
            unconfirmed.remote[remoteId]!!.lastChapterRead shouldBe 7.5
            hook.onChapterRead(manga, 8.0)
            awaitCondition("remote at chapter 8") { unconfirmed.remote[remoteId]?.lastChapterRead == 8.0 }
        } finally {
            sheet.onDispose()
            model.dismiss()
        }
    }

    @Test
    @Order(27)
    fun `a tracker still held when the app starts was never confirmed and is logged out`() {
        val store = Injekt.get<PreferenceStore>().getStringSet(Preference.appStateKey("test_trackers_held"), emptySet())
        val first = TrackerManager(heldStore = store)
        first.holdUntilConfirmed(first.aniList.id)
        store.get() shouldBe setOf(first.aniList.id.toString())
        first.aniList.saveCredentials("5893522", "anilist-token")
        first.aniList.isLoggedIn shouldBe true

        // The app quit before the account was confirmed: the next start logs it out and forgets the hold
        val next = TrackerManager(heldStore = store)
        next.aniList.isLoggedIn shouldBe false
        store.isSet() shouldBe false
        next.get(next.aniList.id) shouldBe next.aniList

        first.release(first.aniList.id)
        store.get() shouldBe emptySet()
    }

    @Test
    @Order(28)
    fun `This is my account right after Not you cannot release the account before it is logged out`() = runBlocking<Unit> {
        val trackers = Injekt.get<TrackerManager>()
        val model = TrackingSettingsScreenModel(openBrowser = {}, showMessage = {}, account = { DesktopTrackerAccount.Account("Reader One") })
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        try {
            model.startOAuthLogin(confirmLater, method)
            model.loginWithRedirect(confirmLater, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
            awaitCondition("pasted login finished") { model.state.value.dialog is TrackingSettingsScreenModel.Dialog.ConfirmAccount }
            trackers.get(confirmLater.id) shouldBe null
            // REVIEW_STEP_ACCOUNT_CONFIRM.md F2: both buttons in one frame, "Not you" first; a logout anywhere else
            // than here takes a moment
            confirmLater.quickThread = Thread.currentThread()
            model.rejectAccount()
            model.confirmAccount()
            (confirmLater.isLoggedIn && trackers.get(confirmLater.id) != null) shouldBe false
            awaitCondition("logged out") { model.state.value.dialog == null && !confirmLater.isLoggedIn }
            // Still held when it was logged out, released after
            confirmLater.foundAtLogout.first() shouldBe false
            awaitCondition("released") { trackers.get(confirmLater.id) == confirmLater }
        } finally {
            confirmLater.quickThread = null
            model.dismiss()
            confirmLater.logout()
        }
    }

    @Test
    @Order(29)
    fun `a cancelled login stays held until it ended, and does not log out the login that followed it`() = runBlocking<Unit> {
        val trackers = Injekt.get<TrackerManager>()
        val messages = CopyOnWriteArrayList<String>()
        val opened = mutableListOf<String>()
        val model = TrackingSettingsScreenModel(
            openBrowser = { opened += it },
            showMessage = { messages += it },
            account = { DesktopTrackerAccount.Account(it.getUsername()) },
        )
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code")
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        try {
            // REVIEW_STEP_ACCOUNT_CONFIRM.md F3: a pasted code (to be confirmed) whose login stores the account after Cancel
            gated.gate = first
            model.startOAuthLogin(gated, method)
            model.loginWithRedirect(gated, method, "code-pasted", invalidMessage = "invalid")
            awaitCondition("login running") { gated.started.get() == 1 }
            model.dismiss()
            trackers.get(gated.id) shouldBe null
            first.complete(Unit)
            awaitCondition("cancelled login ended") { gated.stored.size == 1 && !gated.isLoggedIn && trackers.get(gated.id) != null }
            // Still held when it stored the account, then logged out and released
            gated.stored.single() shouldBe ("code-pasted" to false)

            // Cancelled again, and a new login with this login's state starts before the cancelled one ended
            gated.gate = second
            model.startOAuthLogin(gated, method)
            model.loginWithRedirect(gated, method, "code-pasted-again", invalidMessage = "invalid")
            awaitCondition("login running") { gated.started.get() == 2 }
            model.dismiss()
            model.startOAuthLogin(gated, method)
            val state = opened.last().toHttpUrl().queryParameter("state")
            OAuthRedirectInbox.deliver("komikku://fake-auth?code=code-mine&state=$state") shouldBe true
            delay(300)
            second.complete(Unit)
            awaitCondition("both logins ended") { gated.stored.size == 3 && messages.isNotEmpty() && !model.state.value.busy }
            delay(300)
            gated.stored.drop(1).map { it.first } shouldBe listOf("code-pasted-again", "code-mine")
            gated.stored[1].second shouldBe false
            messages shouldBe listOf(loggedInAs(gated, "code-mine"))
            gated.isLoggedIn shouldBe true
            gated.getUsername() shouldBe "code-mine"
            trackers.get(gated.id) shouldBe gated
        } finally {
            first.complete(Unit)
            second.complete(Unit)
            model.dismiss()
            gated.logout()
        }
    }

    @Test
    @Order(30)
    fun `a login that needs no confirmation ends an earlier hold of the tracker`() = runBlocking<Unit> {
        val trackers = Injekt.get<TrackerManager>()
        val messages = CopyOnWriteArrayList<String>()
        val model = TrackingSettingsScreenModel(openBrowser = {}, showMessage = { messages += it }, account = { DesktopTrackerAccount.Account("Reader One") })
        // REVIEW_STEP_ACCOUNT_CONFIRM.md F4: a hold that escaped the dialog's exits
        trackers.holdUntilConfirmed(confirmLater.id)
        val method = TrackerLoginMethod.OAuthPaste({ "https://tracker.invalid/authorize" }, "fake-auth", "code", boundByPkce = true)
        try {
            model.startOAuthLogin(confirmLater, method)
            model.loginWithRedirect(confirmLater, method, FakeTracker.PASSWORD, invalidMessage = "invalid")
            awaitCondition("login finished") { messages.isNotEmpty() }
            confirmLater.isLoggedIn shouldBe true
            trackers.get(confirmLater.id) shouldBe confirmLater
        } finally {
            model.dismiss()
            confirmLater.logout()
            trackers.release(confirmLater.id)
        }
    }

    @Test
    @Order(31)
    fun `a malformed account answer is an unreadable account, never a name`() = runBlocking<Unit> {
        val trackers = Injekt.get<TrackerManager>()
        val server = MockWebServer().apply { start() }
        try {
            listOf(trackers.aniList, trackers.shikimori, trackers.bangumi, trackers.mangaUpdates).forEach { it.saveCredentials("1", "token") }
            // REVIEW_STEP_ACCOUNT_CONFIRM.md F5: JSON null is no name ("null"), nor a number where a name belongs
            val unreadable = mapOf(
                trackers.aniList to listOf("""{"data":{"Viewer":{"name":null}}}""", """{"data":{"Viewer":null}}""", """{"data":null}""", "not json", "[]"),
                trackers.shikimori to listOf("""{"nickname":null}""", """{"nickname":42}""", """{}""", "null", "<html></html>"),
                trackers.bangumi to listOf("""{"nickname":null,"username":null}""", """{"nickname":"","id":null}""", """{"nickname":42}""", "{"),
                trackers.mangaUpdates to listOf("""{"username":null}""", """{"username":7}""", """{"user_id":"x"}""", ""),
            )
            unreadable.forEach { (tracker, bodies) ->
                bodies.forEach { body ->
                    server.enqueue(MockResponse.Builder().code(200).body(body).build())
                    shouldThrow<Exception> { account(server, tracker) }.message shouldNotBe null
                    server.takeRequest()
                }
            }
            // A null name with a readable number: the number, in words in the dialog
            server.enqueue(MockResponse.Builder().code(200).body("""{"id":42,"nickname":null}""").build())
            account(server, trackers.shikimori) shouldBe DesktopTrackerAccount.Account(null, number = "42")
        } finally {
            listOf(trackers.aniList, trackers.shikimori, trackers.bangumi, trackers.mangaUpdates).forEach { it.logout() }
            server.close()
        }
    }

    @Test
    @Order(32)
    fun `the confirmation names the account in words, with its number and user name`() = runBlocking<Unit> {
        val model = TrackingSettingsScreenModel(openBrowser = {}, showMessage = {})
        val bangumi = Injekt.get<TrackerManager>().bangumi
        val named = DesktopTrackerAccount.Account("Bangumi Reader", number = "873214", username = "bgm-reader")
        model.accountText(bangumi, named) shouldBe loggedInAs(bangumi, "Bangumi Reader")
        model.accountDetails(named) shouldBe listOf(
            app.stringResource(KMR.strings.desktop_tracker_account_username, "bgm-reader"),
            app.stringResource(KMR.strings.desktop_tracker_account_number_detail, "873214"),
        )
        // ANSWER 022: a number alone is said to be one
        val unnamed = DesktopTrackerAccount.Account(null, number = "873214")
        model.accountText(bangumi, unnamed) shouldBe loggedInAs(bangumi, app.stringResource(KMR.strings.desktop_tracker_account_number, "873214"))
        model.accountDetails(unnamed) shouldBe emptyList()
        model.accountText(bangumi, null) shouldBe app.stringResource(KMR.strings.desktop_tracker_logged_in_no_name, bangumi.name)
        model.onDispose()
    }

    private suspend fun trackIdOf(tracker: Tracker) =
        Injekt.get<GetTracks>().await(manga.id).single { it.trackerId == tracker.id }.id

    /**
     * Stores the code it logs in with as the account. [gate] holds back the next login, which waits for it without being
     * cancellable, as a login's network call in flight does; [started] counts the logins that began, [stored] records
     * each stored account and whether the tracker manager found the tracker right after it was stored.
     */
    private class GatedOAuthTracker(id: Long) : OAuthFakeTracker(id) {
        @Volatile
        var gate: CompletableDeferred<Unit>? = null
        val stored = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val started = AtomicInteger()

        override suspend fun login(username: String, password: String) {
            started.incrementAndGet()
            val wait = gate.also { gate = null }
            withContext(NonCancellable) { wait?.await() }
            saveCredentials(password, password)
            stored += password to (Injekt.get<TrackerManager>().get(id) != null)
        }
    }

    /**
     * Its logout takes a moment when it runs on another thread than [quickThread] (a slow disk), and records whether the
     * tracker manager found it (not held) as it began.
     */
    private class SlowLogoutTracker(id: Long) : OAuthFakeTracker(id) {
        @Volatile
        var quickThread: Thread? = null
        val foundAtLogout = CopyOnWriteArrayList<Boolean>()

        override fun logout() {
            val quick = quickThread
            if (quick != null && Thread.currentThread() !== quick) Thread.sleep(300)
            if (quick != null) foundAtLogout += Injekt.get<TrackerManager>().get(id) != null
            super.logout()
        }
    }

    /** Counts its logins; each takes a moment, so a second redirect arrives while the first is running. */
    private class CountingOAuthTracker(id: Long) : OAuthFakeTracker(id) {
        val logins = AtomicInteger()

        override suspend fun login(username: String, password: String) {
            logins.incrementAndGet()
            delay(100)
            super.login(username, password)
        }
    }

    /** Like the OAuth trackers, logs in with only the code (as password) and stores its own user name. */
    private open class OAuthFakeTracker(id: Long) : FakeTracker(id = id, name = "OAuth tracker $id") {
        override suspend fun login(username: String, password: String) {
            if (password != PASSWORD) throw Exception("Wrong code")
            saveCredentials("oauth user", password)
        }
    }
}
