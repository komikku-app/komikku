package eu.kanade.tachiyomi.source

import android.app.Application
import android.content.Context
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.online.all.MergedSource
import exh.log.xLogE
import exh.source.EH_PACKAGE
import exh.source.LOCAL_SOURCE_PACKAGE
import exh.source.MERGED_SOURCE_ID
import exh.source.isEhBasedSource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.icons.FlagEmoji
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

fun Source.getNameForMangaInfo(
    // SY -->
    mergeSources: List<Source>? = null,
    // SY <--
): String {
    val application = Injekt.get<Application>()
    val preferences = Injekt.get<SourcePreferences>()
    val enabledLanguages = preferences.enabledLanguages.get()
        .filterNot { it in listOf("all", "other") }
    val hasOneActiveLanguages = enabledLanguages.size == 1
    val isInEnabledLanguages = lang in enabledLanguages
    return when {
        // SY -->
        !mergeSources.isNullOrEmpty() -> getMergedSourcesString(
            application,
            mergeSources,
            enabledLanguages,
            hasOneActiveLanguages,
        )
        // SY <--
        // KMK -->
        isLocalOrStub() -> toString()
        // KMK <--
        // For edge cases where user disables a source they got manga of in their library.
        hasOneActiveLanguages && !isInEnabledLanguages ->
            // KMK -->
            "$name (${FlagEmoji.getEmojiLangFlag(lang)})"
        // KMK <--
        // Hide the language tag when only one language is used.
        hasOneActiveLanguages && isInEnabledLanguages -> name
        else ->
            // KMK -->
            "$name (${FlagEmoji.getEmojiLangFlag(lang)})"
        // KMK <--
    }
}

// SY -->
private fun getMergedSourcesString(
    context: Context,
    mergeSources: List<Source>,
    enabledLangs: List<String>,
    onlyName: Boolean,
): String {
    // KMK --> Filter out MergedSource itself so it's not displayed in the list
    val realSources = mergeSources.filterNot { it.id == MERGED_SOURCE_ID }
    // KMK <--
    val sourceNames = if (onlyName) {
        realSources.joinToString { source ->
            when {
                // KMK -->
                source.isLocalOrStub() -> source.toString()
                // KMK <--
                source.lang !in enabledLangs ->
                    // KMK -->
                    "${source.name} (${FlagEmoji.getEmojiLangFlag(source.lang)})"
                // KMK <--
                else ->
                    source.name
            }
        }
    } else {
        realSources.joinToString { source ->
            // KMK -->
            if (source.isLocalOrStub()) {
                source.toString()
            } else {
                "${source.name} (${FlagEmoji.getEmojiLangFlag(source.lang)})"
            }
            // KMK <--
        }
    }

    // KMK --> Use the empty-state label when filtering removes every real source,
    // otherwise use the localized format string so RTL languages can reorder the
    // label and the sources as needed.
    return if (sourceNames.isBlank()) {
        context.stringResource(MR.strings.label_merged_entry)
    } else {
        context.stringResource(MR.strings.label_merged_entry_with_sources, sourceNames)
    }
    // KMK <--
}
// SY <--

fun Source.isLocalOrStub(): Boolean = isLocal() || this is StubSource

// KMK -->
fun Source.isIncognitoModeEnabled(incognitoExtensions: Set<String>? = null): Boolean {
    val extensionPackage = when {
        isLocal() -> LOCAL_SOURCE_PACKAGE
        isEhBasedSource() -> EH_PACKAGE
        else -> Injekt.get<ExtensionManager>().getExtensionPackage(id)
    }
    return extensionPackage in (incognitoExtensions ?: Injekt.get<SourcePreferences>().incognitoExtensions.get())
}
// KMK <--

// KMK -->
/**
 * Whether Discord Rich Presence must be hidden for this source.
 *
 * Only a missing source or the local source is safe. The built-in E-Hentai and ExHentai sources are NSFW. A source
 * whose NSFW flag can't be read counts as NSFW: a [StubSource] (its extension isn't installed), or an installed source
 * missing from the extension list (a startup or uninstall race).
 * A [MergedSource] entry is NSFW if any of its child sources is, or if none is found, so pass its [mangaId].
 */
suspend fun Source?.isNsfw(mangaId: Long? = null): Boolean {
    if (this == null || isLocal()) return false
    if (this is StubSource || isEhBasedSource()) return true
    if (this is MergedSource) {
        if (mangaId == null) return true
        val children = Injekt.get<SourceManager>().getMergedSources(mangaId)
            .filterNot { it is MergedSource }
        // No children means the lookup failed (errors become an empty list) or the merge is broken
        return children.isEmpty() || children.any { it.isNsfw() }
    }
    val sourceUsed = Injekt.get<ExtensionManager>().installedExtensionsFlow.value
        .find { ext -> ext.sources.any { it.id == this.id } }
        ?: return true
    return sourceUsed.isNsfw
}
// KMK <--

// KMK -->
/**
 * The source's filters, or none when the extension fails to build them, which would otherwise crash browsing the
 * source. Throwable, not Exception, so an Error (TODO(), a class missing from the app) is caught too.
 */
fun Source.getFilterListOrEmpty(): FilterList = try {
    getFilterList()
} catch (e: Throwable) {
    xLogE("Failed to get the filters of $name ($lang, $id)", e)
    FilterList()
}

/**
 * The source's [HttpSource.baseUrl], or null when the extension fails to give it, which would otherwise crash the
 * screen reading it. Throwable, not Exception, so an Error (TODO(), a class missing from the app) is caught too.
 */
fun HttpSource.baseUrlOrNull(): String? = try {
    baseUrl
} catch (e: Throwable) {
    xLogE("Failed to get the URL of $name ($lang, $id)", e)
    null
}

/** The source's [HttpSource.getHomeUrl], or null when the extension fails to give it, like [baseUrlOrNull]. */
fun HttpSource.getHomeUrlOrNull(): String? = try {
    getHomeUrl()
} catch (e: Throwable) {
    xLogE("Failed to get the home page URL of $name ($lang, $id)", e)
    null
}
// KMK <--
