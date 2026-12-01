package eu.kanade.tachiyomi.data.track

import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.bangumi.Bangumi
import eu.kanade.tachiyomi.data.track.kavita.Kavita
import eu.kanade.tachiyomi.data.track.kitsu.Kitsu
import eu.kanade.tachiyomi.data.track.komga.Komga
import eu.kanade.tachiyomi.data.track.mangaupdates.MangaUpdates
import eu.kanade.tachiyomi.data.track.mdlist.MdList
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.data.track.shikimori.Shikimori
import eu.kanade.tachiyomi.data.track.suwayomi.Suwayomi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import tachiyomi.core.common.preference.Preference

/**
 * KMK: desktop counterpart of the Android `TrackerManager` (same members, ids and tracker order; the
 * trackers themselves are the borrowed Android implementations). Difference: [extraTrackers] are
 * appended, so tests can register an in-test tracker that the borrowed interactors (`TrackChapter`,
 * `AddTracks`, `RefreshTracks`) then find through [get]. MDList is the borrowed tracker (P4), logged in through the MangaDex source (desktop `DesktopTrackerLogin`).
 *
 * A tracker can be held ([holdUntilConfirmed], ANSWER 020): logged in, but its account not yet confirmed by the user.
 * Until it is [released][release], [get], [getAll], [loggedInTrackers] and [loggedInTrackersFlow] leave it out, so no
 * interactor syncs anything to it: every desktop sync path (`TrackChapter`, which the reader hook and the delayed
 * update job use, `RefreshTracks` with `SyncChapterProgressWithTrack`, `AddTracks`, the tracking sheet) finds its
 * trackers here. [heldStore] keeps the held ids across restarts: a tracker still held when the app starts was never
 * confirmed and is logged out.
 */
class TrackerManager(
    extraTrackers: List<Tracker> = emptyList(),
    private val heldStore: Preference<Set<String>>? = null,
) {

    companion object {
        const val ANILIST = 2L
        const val KITSU = 3L
        const val KAVITA = 8L

        // SY --> Mangadex from Neko
        const val MDLIST = 60L
        // SY <--
    }

    val mdList = MdList(MDLIST)

    val myAnimeList = MyAnimeList(1L)
    val aniList = Anilist(ANILIST)
    val kitsu = Kitsu(KITSU)
    val shikimori = Shikimori(4L)
    val bangumi = Bangumi(5L)
    val komga = Komga(6L)
    val mangaUpdates = MangaUpdates(7L)
    val kavita = Kavita(KAVITA)
    val suwayomi = Suwayomi(9L)

    val trackers: List<Tracker> =
        listOf(mdList, myAnimeList, aniList, kitsu, shikimori, bangumi, komga, mangaUpdates, kavita, suwayomi) +
            extraTrackers

    private val held = MutableStateFlow(emptySet<Long>())

    init {
        // The app quit while a login's account was being confirmed: never confirmed, so never synced to
        val unconfirmed = heldStore?.get().orEmpty().mapNotNull(String::toLongOrNull)
        trackers.filter { it.id in unconfirmed }.forEach { it.logout() }
        if (unconfirmed.isNotEmpty()) heldStore?.delete()
    }

    /** Holds [id] until [release]: left out of every lookup below, so nothing is synced to it. */
    fun holdUntilConfirmed(id: Long) = updateHeld { it + id }

    /** Ends the hold of [id]: its account was confirmed, or it was logged out. */
    fun release(id: Long) = updateHeld { it - id }

    private fun updateHeld(change: (Set<Long>) -> Set<Long>) {
        synchronized(held) {
            val ids = change(held.value)
            held.value = ids
            heldStore?.set(ids.mapTo(mutableSetOf()) { it.toString() })
        }
    }

    fun loggedInTrackers() = trackers.filter { it.isLoggedIn && it.id !in held.value }

    fun loggedInTrackersFlow() = combine(trackers.map { it.isLoggedInFlow } + held) { values ->
        val heldIds = values.last() as Set<*>
        trackers.filterIndexed { index, tracker -> values[index] == true && tracker.id !in heldIds }
    }

    fun get(id: Long) = trackers.find { it.id == id && it.id !in held.value }

    fun getAll(ids: Set<Long>) = trackers.filter { it.id in ids && it.id !in held.value }
}
