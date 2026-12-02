package app.komikku.desktop.network

import android.content.Context
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.NetworkPreferences
import okhttp3.OkHttpClient

/**
 * The desktop `NetworkHelper`: `master`'s, whose `client` also logs the traffic ([DesktopHttpLog]) from the "Extra"
 * log level on, read at each request. `master`'s own logging interceptor depends on `EHLogLevel`, which the desktop
 * app does not set (its log level is the desktop log's priority), and logs through OkHttp's platform logger, not the
 * log file. A desktop seam (COORDINATION.md "The branch"): `NetworkHelper.client` is `open` (SY), so `master`'s file
 * is unchanged. The client shares the base client's connection pool, cache, cookie jar and interceptors, and puts
 * [RequestRefusal] (inactive in the app, set by the link check) before them.
 */
class DesktopNetworkHelper(context: Context, preferences: NetworkPreferences) : NetworkHelper(context, preferences) {

    override val client: OkHttpClient by lazy {
        super.client.newBuilder()
            .apply { interceptors().add(0, RequestRefusal) }
            .addNetworkInterceptor(DesktopHttpLog())
            .build()
    }
}
