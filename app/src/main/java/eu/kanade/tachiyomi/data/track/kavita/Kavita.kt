package eu.kanade.tachiyomi.data.track.kavita

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.sourcePreferences
import exh.source.KAVITA_IDS
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import uy.kohesive.injekt.injectLazy
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicIntegerArray
import tachiyomi.domain.track.model.Track as DomainTrack

class Kavita(id: Long) : BaseTracker(id, "Kavita"), EnhancedTracker {

    companion object {
        const val UNREAD = 1L
        const val READING = 2L
        const val COMPLETED = 3L
    }

    var authentications: OAuth? = null

    private val interceptor by lazy { KavitaInterceptor(this) }
    val api by lazy { KavitaApi(client, interceptor) }

    private val sourceManager: SourceManager by injectLazy()

    // KMK -->
    /** One lock per Kavita source, so parallel requests to a server without a token fetch it only once. */
    private val tokenLocks = List(3) { Any() }

    /** How many token requests each Kavita source has made, so a request that waited for one uses its result. */
    private val tokenAttempts = AtomicIntegerArray(3)
    // KMK <--

    override fun getLogo(): Int = R.drawable.brand_kavita

    override fun getStatusList(): List<Long> = listOf(UNREAD, READING, COMPLETED)

    override fun getStatus(status: Long): StringResource? = when (status) {
        UNREAD -> MR.strings.unread
        READING -> MR.strings.reading
        COMPLETED -> MR.strings.completed
        else -> null
    }

    override fun getReadingStatus(): Long = READING

    override fun getRereadingStatus(): Long = -1

    override fun getCompletionStatus(): Long = COMPLETED

    override fun getScoreList(): ImmutableList<String> = persistentListOf()

    override fun displayScore(track: DomainTrack): String = ""

    override suspend fun update(track: Track, didReadChapter: Boolean): Track {
        if (track.status != COMPLETED) {
            if (didReadChapter) {
                if (track.last_chapter_read.toLong() == track.total_chapters && track.total_chapters > 0) {
                    track.status = COMPLETED
                } else {
                    track.status = READING
                }
            }
        }
        return api.updateProgress(track)
    }

    override suspend fun bind(track: Track, hasReadChapters: Boolean): Track {
        return track
    }

    override suspend fun search(query: String): List<TrackSearch> {
        TODO("Not yet implemented: search")
    }

    override suspend fun refresh(track: Track): Track {
        val remoteTrack = api.getTrackSearch(track.tracking_url)
        track.copyPersonalFrom(remoteTrack)
        track.total_chapters = remoteTrack.total_chapters
        return track
    }

    override suspend fun login(username: String, password: String) {
        saveCredentials("user", "pass")
    }

    // [Tracker].isLogged works by checking that credentials are saved.
    // By saving dummy, unused credentials, we can activate the tracker simply by login/logout
    override fun loginNoop() {
        saveCredentials("user", "pass")
    }

    // KMK -->
    override fun getAcceptedSources() = KAVITA_IDS
    // KMK <--

    override suspend fun match(manga: Manga): TrackSearch? =
        try {
            api.getTrackSearch(manga.url)
        } catch (e: Exception) {
            null
        }

    override fun isTrackFrom(track: DomainTrack, manga: Manga, source: Source?): Boolean =
        track.remoteUrl == manga.url && source?.let { accept(it) } == true

    override fun migrateTrack(track: DomainTrack, manga: Manga, newSource: Source): DomainTrack? =
        if (accept(newSource)) {
            track.copy(remoteUrl = manga.url)
        } else {
            null
        }

    // KMK -->
    /**
     * Fetches a token for each configured Kavita source that has none yet, or only for the one whose API URL is
     * [apiUrl]. Tokens already fetched for the other servers are kept, so one server's failure doesn't log the
     * others out.
     */
    fun loadOAuth(apiUrl: String? = null) {
        val oauth = synchronized(this) { authentications ?: OAuth().also { authentications = it } }
        // KMK <--
        for (id in 1..3) {
            val authentication = oauth.authentications[id - 1]
            val sourceId by lazy {
                val key = "kavita_$id/all/1" // Hardcoded versionID to 1
                val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
                (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }
                    .reduce(Long::or) and Long.MAX_VALUE
            }
            // KMK -->
            // The source is missing when the extension isn't installed or sources haven't loaded yet
            val source = sourceManager.get(sourceId) as? ConfigurableSource ?: continue
            val preferences = source.sourcePreferences()
            // KMK <--

            val prefApiUrl = preferences.getString("APIURL", "")
            val prefApiKey = preferences.getString("APIKEY", "")
            if (prefApiUrl.isNullOrEmpty() || prefApiKey.isNullOrEmpty()) {
                // Source not configured. Skip
                continue
            }
            // KMK -->
            // Another server's failure must not hold up or abort a request to this one
            if (apiUrl != null && prefApiUrl != apiUrl) continue
            // KMK <--

            // KMK -->
            val attemptsBefore = tokenAttempts[id - 1]
            val token = synchronized(tokenLocks[id - 1]) {
                val fetched = oauth.getToken(prefApiUrl)
                when {
                    // A request that waited here finds the token the one before it fetched
                    !fetched.isNullOrEmpty() -> fetched
                    // Another request tried while this one waited and got no token (e.g. timed out): don't try again
                    // right away, or every waiting request would wait for its own attempt in turn
                    tokenAttempts[id - 1] != attemptsBefore -> null
                    else -> try {
                        api.getNewToken(apiUrl = prefApiUrl, apiKey = prefApiKey)?.also { newToken ->
                            if (newToken.isNotEmpty()) authentication.set(prefApiUrl, newToken)
                        }
                    } finally {
                        tokenAttempts.incrementAndGet(id - 1)
                    }
                }
            }
            // KMK <--
            if (token.isNullOrEmpty()) {
                // Source is not accessible. Skip
                continue
            }
        }
        authentications = oauth
    }

    // KMK -->
    override fun hasNotStartedReading(status: Long): Boolean = status == UNREAD
    // KMK <--
}
