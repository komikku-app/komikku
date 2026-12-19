package tachiyomi.domain.history.service

import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.preference.getEnum
import tachiyomi.domain.updates.service.USE_PANORAMA_COVER_PREF

class HistoryPreferences(
    private val preferenceStore: PreferenceStore,
) {

    val filterUnfinishedManga: Preference<TriState> = preferenceStore.getEnum(
        "pref_filter_history_unfinished_manga",
        TriState.DISABLED,
    )

    val filterUnfinishedChapter: Preference<TriState> = preferenceStore.getEnum(
        "pref_filter_history_unfinished_chapter",
        TriState.DISABLED,
    )

    val filterNonLibraryManga: Preference<TriState> = preferenceStore.getEnum(
        "pref_filter_history_non_library_manga",
        TriState.DISABLED,
    )

    val usePanoramaCover: Preference<Boolean> = preferenceStore.getBoolean(
        USE_PANORAMA_COVER_PREF,
        false,
    )
}
