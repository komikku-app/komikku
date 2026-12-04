package exh.source

import exh.log.EHLogLevel
import exh.log.EHLogLevel.Companion.EH_LOG_LEVEL_PREF
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.release.service.AppUpdatePolicy

class ExhPreferences(
    private val preferenceStore: PreferenceStore,
) {
    // KMK -->
    val appShouldAutoUpdate: Preference<Set<String>> = preferenceStore.getStringSet(
        "should_auto_update",
        setOf(
            AppUpdatePolicy.DEVICE_ONLY_ON_WIFI,
        ),
    )
    // KMK <--

    // SY -->
    val isHentaiEnabled: Preference<Boolean> = preferenceStore.getBoolean("eh_is_hentai_enabled", false)

    // KMK -->
    val ehIncognitoMode: Preference<Boolean> = preferenceStore.getBoolean("eh_incognito_mode", false)
    // KMK <--

    val enableExhentai: Preference<Boolean> = preferenceStore.getBoolean(Preference.privateKey("enable_exhentai"), false)

    val imageQuality: Preference<String> = preferenceStore.getString("ehentai_quality", "auto")

    val useHentaiAtHome: Preference<Int> = preferenceStore.getInt("eh_enable_hah", 0)

    val useJapaneseTitle: Preference<Boolean> = preferenceStore.getBoolean("use_jp_title", false)

    val exhUseOriginalImages: Preference<Boolean> = preferenceStore.getBoolean("eh_useOrigImages", false)

    val ehTagFilterValue: Preference<Int> = preferenceStore.getInt("eh_tag_filtering_value", 0)

    val ehTagWatchingValue: Preference<Int> = preferenceStore.getInt("eh_tag_watching_value", 0)

    // EH Cookies
    val memberIdVal: Preference<String> = preferenceStore.getString(Preference.privateKey("eh_ipb_member_id"), "")

    val passHashVal: Preference<String> = preferenceStore.getString(Preference.privateKey("eh_ipb_pass_hash"), "")
    val igneousVal: Preference<String> = preferenceStore.getString(Preference.privateKey("eh_igneous"), "")
    val ehSettingsProfile: Preference<Int> = preferenceStore.getInt(Preference.privateKey("eh_ehSettingsProfile"), -1)
    val exhSettingsProfile: Preference<Int> = preferenceStore.getInt(Preference.privateKey("eh_exhSettingsProfile"), -1)
    val exhSettingsKey: Preference<String> = preferenceStore.getString(Preference.privateKey("eh_settingsKey"), "")
    val exhSessionCookie: Preference<String> = preferenceStore.getString(Preference.privateKey("eh_sessionCookie"), "")
    val exhHathPerksCookies: Preference<String> = preferenceStore.getString(Preference.privateKey("eh_hathPerksCookie"), "")

    val exhShowSyncIntro: Preference<Boolean> = preferenceStore.getBoolean("eh_show_sync_intro", true)

    val exhReadOnlySync: Preference<Boolean> = preferenceStore.getBoolean("eh_sync_read_only", false)

    val exhLenientSync: Preference<Boolean> = preferenceStore.getBoolean("eh_lenient_sync", false)

    val exhFavoritesSyncSort: Preference<String> = preferenceStore.getString(
        "eh_favorites_sync_sort",
        ExhFavoritesSyncSort.FAVORITED,
    )

    val exhShowSettingsUploadWarning: Preference<Boolean> = preferenceStore.getBoolean("eh_showSettingsUploadWarning2", true)

    // KMK -->
    fun logLevel(isDebugBuildType: Boolean) = preferenceStore.getInt(EH_LOG_LEVEL_PREF, EHLogLevel.defaultLogLevel(isDebugBuildType))
    // KMK <--

    val exhAutoUpdateFrequency: Preference<Int> = preferenceStore.getInt("eh_auto_update_frequency", 1)

    val exhAutoUpdateRequirements: Preference<Set<String>> = preferenceStore.getStringSet("eh_auto_update_restrictions", emptySet())

    val exhAutoUpdateStats: Preference<String> = preferenceStore.getString(Preference.appStateKey("eh_auto_update_stats"), "")

    val exhWatchedListDefaultState: Preference<Boolean> = preferenceStore.getBoolean("eh_watched_list_default_state", false)

    val exhSettingsLanguages: Preference<String> = preferenceStore.getString(
        "eh_settings_languages",
        "false*false*false\nfalse*false*false\nfalse*false*false\nfalse*false*false\nfalse*false*false\n" +
            "false*false*false\nfalse*false*false\nfalse*false*false\nfalse*false*false\nfalse*false*false\n" +
            "false*false*false\nfalse*false*false\nfalse*false*false\nfalse*false*false\nfalse*false*false\n" +
            "false*false*false\nfalse*false*false",
    )

    val exhEnabledCategories: Preference<String> = preferenceStore.getString(
        "eh_enabled_categories",
        "false,false,false,false,false,false,false,false,false,false",
    )

    val enhancedEHentaiView: Preference<Boolean> = preferenceStore.getBoolean("enhanced_e_hentai_view", true)
}

object ExhFavoritesSyncSort {
    const val FAVORITED = "fs_f"
    const val PUBLISHED = "fs_p"
}
