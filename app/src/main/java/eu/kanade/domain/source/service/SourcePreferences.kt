package eu.kanade.domain.source.service

import eu.kanade.domain.source.interactor.SetMigrateSorting
import eu.kanade.domain.source.model.BlacklistedSeriesEntry
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SourceFilter
import eu.kanade.tachiyomi.util.lang.toBlacklistNormalizedTitle
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import mihon.domain.migration.models.MigrationFlag
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.core.common.preference.getEnum
import tachiyomi.core.common.preference.getLongArray
import tachiyomi.domain.library.model.LibraryDisplayMode
import kotlin.math.max

class SourcePreferences(
    preferenceStore: PreferenceStore,
) {

    // KMK -->
    private val blacklistSerializer = ListSerializer(BlacklistedSeriesEntry.serializer())
    // KMK <--

    val sourceDisplayMode: Preference<LibraryDisplayMode> = preferenceStore.getObjectFromString(
        "pref_display_mode_catalogue",
        LibraryDisplayMode.default,
        LibraryDisplayMode.Serializer::serialize,
        LibraryDisplayMode.Serializer::deserialize,
    )

    val enabledLanguages: Preference<Set<String>> = preferenceStore.getStringSet(
        "source_languages",
        LocaleHelper.getDefaultEnabledLanguages(),
    )

    val disabledSources: Preference<Set<String>> = preferenceStore.getStringSet("hidden_catalogues", emptySet())

    val incognitoExtensions: Preference<Set<String>> = preferenceStore.getStringSet("incognito_extensions", emptySet())

    val pinnedSources: Preference<Set<String>> = preferenceStore.getStringSet(
        // KMK -->
        PINNED_SOURCES_PREF_KEY,
        // KMK <--
        emptySet(),
    )

    val lastUsedSource: Preference<Long> = preferenceStore.getLong(
        Preference.appStateKey("last_catalogue_source"),
        -1,
    )

    val showNsfwSource: Preference<Boolean> = preferenceStore.getBoolean("show_nsfw_source", true)

    val migrationSortingMode: Preference<SetMigrateSorting.Mode> = preferenceStore.getEnum(
        "pref_migration_sorting",
        SetMigrateSorting.Mode.ALPHABETICAL,
    )

    val migrationSortingDirection: Preference<SetMigrateSorting.Direction> = preferenceStore.getEnum(
        "pref_migration_direction",
        SetMigrateSorting.Direction.ASCENDING,
    )

    val hideInLibraryItems: Preference<Boolean> = preferenceStore.getBoolean("browse_hide_in_library_items", false)

    // KMK -->
    val enableSeriesBlacklist: Preference<Boolean> = preferenceStore.getBoolean("enable_series_blacklist", true)

    val blacklistSortMode: Preference<BlacklistSortMode> = preferenceStore.getEnum(
        "blacklist_sort_mode",
        BlacklistSortMode.ALPHABETICAL,
    )

    val blacklistedSeries: Preference<List<BlacklistedSeriesEntry>> = preferenceStore.getObjectFromString(
        "series_blacklist",
        emptyList(),
        serializer = { entries ->
            Json.encodeToString(blacklistSerializer, sanitizeBlacklistedSeries(entries))
        },
        deserializer = { value ->
            sanitizeBlacklistedSeries(
                runCatching { Json.decodeFromString(blacklistSerializer, value) }.getOrDefault(emptyList()),
            )
        },
    )

    /** Normalized titles to hide, empty while the blacklist is disabled */
    fun blacklistedTitles(): Set<String> = blacklistedTitles(enableSeriesBlacklist.get(), blacklistedSeries.get())

    fun blacklistedTitlesChanges(): Flow<Set<String>> =
        combine(enableSeriesBlacklist.changes(), blacklistedSeries.changes(), ::blacklistedTitles)

    private fun blacklistedTitles(enabled: Boolean, entries: List<BlacklistedSeriesEntry>): Set<String> =
        if (enabled) entries.mapTo(mutableSetOf()) { it.normalizedTitle } else emptySet()

    fun addBlacklistedSeries(title: String): Boolean {
        val originalTitle = title.trim()
        val normalizedTitle = originalTitle.toBlacklistNormalizedTitle()
        if (originalTitle.isBlank() || normalizedTitle.isBlank()) return false

        var added = false
        blacklistedSeries.getAndSet { entries ->
            if (entries.any { it.normalizedTitle == normalizedTitle }) {
                added = false
                entries
            } else {
                added = true
                entries + BlacklistedSeriesEntry(
                    originalTitle = originalTitle,
                    normalizedTitle = normalizedTitle,
                    addedAt = System.currentTimeMillis(),
                )
            }
        }
        return added
    }

    fun removeBlacklistedSeries(normalizedTitle: String) {
        blacklistedSeries.getAndSet { entries ->
            entries.filterNot { it.normalizedTitle == normalizedTitle }
        }
    }
    // KMK <--

    // KMK -->
    val hideInLibraryFeedItems: Preference<Boolean> = preferenceStore.getBoolean("feed_hide_in_library_items", false)
    // KMK <--

    @Deprecated("Use ExtensionRepoRepository instead", replaceWith = ReplaceWith("ExtensionRepoRepository.getAll()"))
    val extensionRepos: Preference<Set<String>> = preferenceStore.getStringSet("extension_repos", emptySet())

    val extensionUpdatesCount: Preference<Int> = preferenceStore.getInt("ext_updates_count", 0)

    val trustedExtensions: Preference<Set<String>> = preferenceStore.getStringSet(
        Preference.appStateKey("trusted_extensions"),
        emptySet(),
    )

    val globalSearchFilterState: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("has_filters_toggle_state"),
        false,
    )

    val migrationSources: Preference<List<Long>> = preferenceStore.getLongArray("migration_sources", emptyList())

    val migrationFlags: Preference<Set<MigrationFlag>> = preferenceStore.getObjectFromInt(
        key = "migration_flags",
        defaultValue = MigrationFlag.entries.toSet(),
        serializer = { MigrationFlag.toBit(it) },
        deserializer = { value: Int -> MigrationFlag.fromBit(value) },
    )

    val migrationDeepSearchMode: Preference<Boolean> = preferenceStore.getBoolean("migration_deep_search", false)

    val migrationPrioritizeByChapters: Preference<Boolean> = preferenceStore.getBoolean(
        "migration_prioritize_by_chapters",
        false,
    )

    val migrationHideUnmatched: Preference<Boolean> = preferenceStore.getBoolean("migration_hide_unmatched", false)

    val migrationHideWithoutUpdates: Preference<Boolean> = preferenceStore.getBoolean(
        "migration_hide_without_updates",
        false,
    )

    // KMK -->
    val migrationSmartSearchSingleEntry: Preference<Boolean> = preferenceStore.getBoolean("migration_smart_search_single_entry", false)

    val globalSearchPinnedState: Preference<SourceFilter> = preferenceStore.getEnum(
        Preference.appStateKey("global_search_pinned_toggle_state"),
        SourceFilter.PinnedOnly,
    )

    val disabledRepos: Preference<Set<String>> = preferenceStore.getStringSet("disabled_repos", emptySet())
    // KMK <--

    // SY -->
    val enableSourceBlacklist: Preference<Boolean> = preferenceStore.getBoolean("eh_enable_source_blacklist", true)

    val sourcesTabCategories: Preference<Set<String>> = preferenceStore.getStringSet("sources_tab_categories", mutableSetOf())

    val sourcesTabCategoriesFilter: Preference<Boolean> = preferenceStore.getBoolean("sources_tab_categories_filter", false)

    val sourcesTabSourcesInCategories: Preference<Set<String>> = preferenceStore.getStringSet("sources_tab_source_categories", mutableSetOf())

    val dataSaver: Preference<DataSaver> = preferenceStore.getEnum("data_saver", DataSaver.NONE)

    val dataSaverIgnoreJpeg: Preference<Boolean> = preferenceStore.getBoolean("ignore_jpeg", false)

    val dataSaverIgnoreGif: Preference<Boolean> = preferenceStore.getBoolean("ignore_gif", true)

    val dataSaverImageQuality: Preference<Int> = preferenceStore.getInt("data_saver_image_quality", 80)

    val dataSaverImageFormatJpeg: Preference<Boolean> = preferenceStore.getBoolean("data_saver_image_format_jpeg", false)

    val dataSaverServer: Preference<String> = preferenceStore.getString("data_saver_server", "")

    val dataSaverColorBW: Preference<Boolean> = preferenceStore.getBoolean("data_saver_color_bw", false)

    val dataSaverExcludedSources: Preference<Set<String>> = preferenceStore.getStringSet("data_saver_excluded", emptySet())

    val dataSaverDownloader: Preference<Boolean> = preferenceStore.getBoolean("data_saver_downloader", true)

    enum class DataSaver {
        NONE,
        BANDWIDTH_HERO,
        WSRV_NL,
    }

    val allowLocalSourceHiddenFolders: Preference<Boolean> = preferenceStore.getBoolean("allow_local_source_hidden_folders", false)

    val preferredMangaDexId: Preference<String> = preferenceStore.getString("preferred_mangaDex_id", "0")

    val mangadexSyncToLibraryIndexes: Preference<Set<String>> = preferenceStore.getStringSet(
        "pref_mangadex_sync_to_library_indexes",
        emptySet(),
    )

    val recommendationSearchFlags: Preference<Int> = preferenceStore.getInt("rec_search_flags", Int.MAX_VALUE)
    // SY <--

    // KMK -->
    val relatedMangas: Preference<Boolean> = preferenceStore.getBoolean("related_mangas", true)

    enum class BlacklistSortMode {
        ALPHABETICAL,
        ADDED_AT_DESC,
        ADDED_AT_ASC,
    }

    companion object {
        const val PINNED_SOURCES_PREF_KEY = "pinned_catalogues"
    }
    // KMK <--

    // KMK -->
    private fun sanitizeBlacklistedSeries(entries: List<BlacklistedSeriesEntry>): List<BlacklistedSeriesEntry> {
        val now = System.currentTimeMillis()
        val backfillBase = max(1L, now - entries.size)
        return entries
            .mapIndexedNotNull { index, entry ->
                val originalTitle = entry.originalTitle.trim()
                val normalizedTitle = originalTitle.toBlacklistNormalizedTitle()
                if (originalTitle.isBlank() || normalizedTitle.isBlank()) {
                    null
                } else {
                    BlacklistedSeriesEntry(
                        originalTitle = originalTitle,
                        normalizedTitle = normalizedTitle,
                        // Backfill missing timestamps from legacy records.
                        addedAt = if (entry.addedAt > 0L) entry.addedAt else backfillBase + index,
                    )
                }
            }
            .distinctBy(BlacklistedSeriesEntry::normalizedTitle)
    }
    // KMK <--
}
