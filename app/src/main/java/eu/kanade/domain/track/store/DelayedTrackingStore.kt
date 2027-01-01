package eu.kanade.domain.track.store

import android.content.Context
import androidx.core.content.edit
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

class DelayedTrackingStore(context: Context) {

    /**
     * Preference file where queued tracking updates are stored.
     */
    private val preferences = context.getSharedPreferences("tracking_queue", Context.MODE_PRIVATE)

    /* KMK --> */ @Synchronized /* KMK <-- */
    fun add(trackId: Long, lastChapterRead: Double) {
        val previousLastChapterRead = preferences.getFloat(trackId.toString(), 0f)
        if (lastChapterRead > previousLastChapterRead) {
            logcat(LogPriority.DEBUG) { "Queuing track item: $trackId, last chapter read: $lastChapterRead" }
            preferences.edit {
                putFloat(trackId.toString(), lastChapterRead.toFloat())
            }
        }
    }

    fun remove(trackId: Long) {
        preferences.edit {
            remove(trackId.toString())
        }
    }

    // KMK -->
    /**
     * @return the chapter waiting for [trackId], or null if there is none.
     */
    fun get(trackId: Long): Float? {
        return if (preferences.contains(trackId.toString())) preferences.getFloat(trackId.toString(), 0f) else null
    }

    /**
     * Removes the chapter waiting for [trackId], unless a later one than [lastChapterRead] was queued meanwhile.
     */
    @Synchronized
    fun removeUpTo(trackId: Long, lastChapterRead: Float) {
        val queued = get(trackId) ?: return
        if (queued <= lastChapterRead) remove(trackId)
    }
    // KMK <--

    fun getItems(): List<DelayedTrackingItem> {
        return preferences.all.mapNotNull {
            DelayedTrackingItem(
                trackId = it.key.toLong(),
                lastChapterRead = it.value.toString().toFloat(),
            )
        }
    }

    data class DelayedTrackingItem(
        val trackId: Long,
        val lastChapterRead: Float,
    )
}
