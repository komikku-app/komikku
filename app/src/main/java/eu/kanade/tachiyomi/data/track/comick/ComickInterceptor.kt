package eu.kanade.tachiyomi.data.track.comick

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.comick.dto.ComickOAuth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.Response
import uy.kohesive.injekt.injectLazy
import java.io.IOException

// KMK -->
class ComickInterceptor(private val comick: Comick) : Interceptor {
    private val json: Json by injectLazy()

    @Volatile private var oauth: ComickOAuth? = comick.restoreToken()

    @Volatile private var sessionRevision = 0L

    private val refreshLock = Any()

    override fun intercept(chain: Interceptor.Chain): Response {
        val initialSession = currentSession()
        var token = initialSession.first ?: throw IOException("Not authenticated with Comick")
        var revision = initialSession.second
        if (token.isExpired()) {
            refresh(chain, token, revision)
            val refreshedSession = currentSession()
            token = refreshedSession.first ?: throw IOException("Not authenticated with Comick")
            revision = refreshedSession.second
        }

        val response = chain.proceed(chain.request().withAuth(token))
        if (response.code != 401) return response

        response.close()
        val latestSession = currentSession()
        val latestToken = latestSession.first ?: throw IOException("Not authenticated with Comick")
        token = if (latestToken !== token && !latestToken.isExpired()) {
            latestToken
        } else {
            refresh(chain, latestToken, latestSession.second)
        }
        return chain.proceed(chain.request().withAuth(token))
    }

    private fun currentSession(): Pair<ComickOAuth?, Long> = synchronized(this) {
        syncTokenFromPreferences()
        oauth to sessionRevision
    }

    // KMK -->
    internal fun syncAuthState(): Long {
        return currentSession().second
    }
    // KMK <--

    private fun syncTokenFromPreferences() {
        val persisted = comick.restoreToken()
        if (persisted != oauth) {
            oauth = persisted
            sessionRevision++
            comick.onAuthChanged()
        }
    }

    private fun refresh(chain: Interceptor.Chain, previous: ComickOAuth, expectedRevision: Long): ComickOAuth {
        return synchronized(refreshLock) {
            refreshSerialized(chain, previous, expectedRevision)
        }
    }

    private fun refreshSerialized(chain: Interceptor.Chain, previous: ComickOAuth, expectedRevision: Long): ComickOAuth {
        synchronized(this) {
            syncTokenFromPreferences()
            if (sessionRevision != expectedRevision) {
                return oauth?.takeUnless { it.isExpired() }
                    ?: throw IOException("Not authenticated with Comick")
            }
            if (oauth !== previous && oauth?.isExpired() == false) return oauth!!
        }
        val refreshToken = previous.refreshToken ?: run {
            logoutIfCurrent(expectedRevision)
            throw IOException("Comick session expired; sign in again")
        }
        val response = chain.proceed(ComickApi.refreshTokenRequest(refreshToken))
        if (!response.isSuccessful) {
            val errorBody = response.use { it.body.string() }
            if (errorBody.isInvalidGrant()) {
                logoutIfCurrent(expectedRevision)
                throw IOException("Comick session expired; sign in again")
            }
            throw IOException("Unable to refresh Comick session (HTTP ${response.code})")
        }
        val refreshed = response.use { json.decodeFromString<ComickOAuth>(it.body.string()) }
        val refreshedWithRefreshToken = if (refreshed.refreshToken.isNullOrBlank()) {
            refreshed.copy(refreshToken = previous.refreshToken)
        } else {
            refreshed
        }
        return synchronized(this) {
            syncTokenFromPreferences()
            if (sessionRevision != expectedRevision || oauth !== previous) {
                return@synchronized oauth?.takeUnless { it.isExpired() }
                    ?: throw IOException("Comick session changed during token refresh")
            }
            oauth = refreshedWithRefreshToken
            sessionRevision++
            comick.saveToken(refreshedWithRefreshToken)
            refreshedWithRefreshToken
        }
    }

    private fun logoutIfCurrent(expectedRevision: Long) {
        synchronized(this) {
            syncTokenFromPreferences()
            if (sessionRevision == expectedRevision) comick.logout()
        }
    }

    private fun okhttp3.Request.withAuth(token: ComickOAuth) = newBuilder()
        .header("Authorization", "Bearer ${token.accessToken}")
        .header("User-Agent", "Komikku/${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
        .build()

    private fun String.isInvalidGrant(): Boolean = runCatching {
        json.parseToJsonElement(this).jsonObject["error"]?.jsonPrimitive?.content == "invalid_grant"
    }.getOrDefault(false)

    @Synchronized
    fun setAuth(value: ComickOAuth?) {
        sessionRevision++
        oauth = value
        comick.saveToken(value)
        comick.onAuthChanged()
    }
}
// KMK <--
