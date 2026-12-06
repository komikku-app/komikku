package tachiyomi.domain.release.interactor

import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService
import java.time.Instant
import java.time.temporal.ChronoUnit

class GetApplicationRelease(
    private val service: ReleaseService,
    private val preferenceStore: PreferenceStore,
) {

    private val lastChecked: Preference<Long> by lazy {
        preferenceStore.getLong(Preference.appStateKey("last_app_check"), 0)
    }

    // KMK -->
    /**
     * Commit count of the build which made the last check, so a freshly updated app checks for
     * the next update right away instead of waiting for [lastChecked] to expire.
     */
    private val lastCheckedCommitCount: Preference<Int> by lazy {
        preferenceStore.getInt(Preference.appStateKey("last_app_check_commit_count"), 0)
    }
    // KMK <--

    // KMK -->
    /**
     * Checks for a release newer than the installed version.
     *
     * An update is available when any release is newer than the installed version. The returned
     * release is the smallest version above the installed one, so the app updates one version at a
     * time. Only the first page of releases (30) is fetched: if the installed version is older than
     * all of them, the oldest release in that page is returned.
     *
     * With [Arguments.peek], all newer releases are returned combined and the check isn't recorded,
     * so it doesn't throttle the real update checks.
     */
    // KMK <--
    suspend fun await(arguments: Arguments): Result {
        val now = Instant.now()

        // Limit checks to once every 3 days at most
        val nextCheckTime = Instant.ofEpochMilli(lastChecked.get()).plus(2, ChronoUnit.DAYS)
        if (!arguments.forceCheck && now.isBefore(nextCheckTime) &&
            // KMK -->
            // Check right away after the app was updated
            lastCheckedCommitCount.get() == arguments.commitCount
            // KMK <--
        ) {
            return Result.NoNewUpdate
        }

        // KMK -->
        // Thrown so the callers' error handling reports it, instead of never finding an update
        val currentVersion = arguments.currentVersion()
            ?: throw IllegalStateException("Can't parse the installed version name: ${arguments.versionName}")
        val newerReleases = service.releaseNotes(arguments)
            .filter { !it.preRelease }
            .mapNotNull { release ->
                parseReleaseVersion(arguments.isPreview, release.version)
                    ?.takeIf { compareReleaseVersions(it, currentVersion) > 0 }
                    ?.let { release to it }
            }
        if (newerReleases.isEmpty()) return Result.NoNewUpdate
        if (arguments.peek) {
            // Checks another repository ("What's coming"), so it isn't recorded as an update check
            return Result.NewUpdate(
                newerReleases
                    // GitHub lists releases by publish date, not version
                    .sortedWith { a, b -> compareReleaseVersions(b.second, a.second) }
                    .map { it.first }
                    .getLatest()!!,
            )
        }
        // KMK <--

        lastChecked.set(now.toEpochMilli())

        // KMK -->
        lastCheckedCommitCount.set(arguments.commitCount)
        val next = newerReleases.minWith { a, b -> compareReleaseVersions(a.second, b.second) }.first
        return Result.NewUpdate(listOf(next).getLatest()!!)
        // KMK <--
    }

    // KMK -->
    /**
     * Release notes of the installed version and the releases before it.
     */
    suspend fun awaitReleaseNotes(arguments: Arguments): Result {
        val releases = service.releaseNotes(arguments)
            .filter { !it.preRelease }

        val currentVersion = arguments.currentVersion()
        val installedReleases = if (currentVersion != null) {
            releases.filter { release ->
                parseReleaseVersion(arguments.isPreview, release.version)
                    ?.let { compareReleaseVersions(it, currentVersion) <= 0 }
                    ?: false
            }
        } else {
            releases
        }

        val latest = installedReleases
            // GitHub lists releases by publish date, not version
            .sortedByVersionDescending(arguments.isPreview)
            .getLatest()
            ?: return Result.NoNewUpdate
        return Result.NewUpdate(latest)
    }

    /**
     * Replaces upstream's `isNewVersion`, see [parseReleaseVersion] and [compareReleaseVersions].
     *
     * Preview (beta) version compares with current's [Arguments.commitCount] ("r1234").
     *
     * Release (stable) version compares with current's [Arguments.versionName] ("v0.1.2").
     */
    private fun Arguments.currentVersion(): List<Int>? {
        return if (isPreview) {
            listOf(commitCount)
        } else {
            parseReleaseVersion(isPreview = false, versionTag = versionName)
        }
    }
    // KMK <--

    data class Arguments(
        val isFoss: Boolean,
        /** If current version is Preview (beta) build */
        val isPreview: Boolean,
        /** Commit count of current version */
        val commitCount: Int,
        /** Current version name, could be version tag (v0.1.2) or commit count (r1234) */
        val versionName: String,
        /** Repository name */
        val repository: String,
        /** Force check for new update */
        val forceCheck: Boolean = false,
        // KMK -->
        /**
         * Only peeking at upcoming releases ("What's coming"): return all newer releases combined
         * instead of the next one, and don't record the check
         */
        val peek: Boolean = false,
        // KMK <--
    )

    sealed interface Result {
        data class NewUpdate(val release: Release) : Result
        data object NoNewUpdate : Result
        data object OsTooOld : Result
    }
}

// KMK -->
internal fun List<Release>.getLatest(): Release? {
    return firstOrNull()
        ?.copy(
            info = joinToString("\r-----\r") {
                "## ${it.version}\r\r" +
                    it.info
            },
        )
}

/**
 * Parses a version tag into comparable numbers, or null if it can't be parsed.
 *
 * Preview (beta) builds: releases in "komikku-app/komikku-preview" repo, tagged like "r1234".
 *
 * Release (stable) builds: releases in "komikku-app/komikku" repo, tagged like "v0.1.2". A suffix
 * after "-" (like the commit count of debug builds, "0.1.2-1234") is ignored.
 */
internal fun parseReleaseVersion(isPreview: Boolean, versionTag: String): List<Int>? {
    return if (isPreview) {
        // Removes prefixes like "r"
        versionTag.replace("[^\\d.]".toRegex(), "").toIntOrNull()?.let(::listOf)
    } else {
        // Removes prefixes like "v"
        versionTag.substringBefore('-')
            .replace("[^\\d.]".toRegex(), "")
            .split(".")
            .map { it.toIntOrNull() ?: return null }
    }
}

/**
 * Sorts releases from the highest version to the lowest, releases whose version can't be parsed
 * last (in their original order).
 */
internal fun List<Release>.sortedByVersionDescending(isPreview: Boolean): List<Release> {
    return map { it to parseReleaseVersion(isPreview, it.version) }
        .sortedWith { (_, a), (_, b) ->
            when {
                a == null && b == null -> 0
                a == null -> 1
                b == null -> -1
                else -> compareReleaseVersions(b, a)
            }
        }
        .map { it.first }
}

/**
 * Compares versions from [parseReleaseVersion] number by number, missing numbers count as 0
 * (so "1.2" equals "1.2.0").
 */
internal fun compareReleaseVersions(a: List<Int>, b: List<Int>): Int {
    for (i in 0..<maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
        if (diff != 0) return diff
    }
    return 0
}
// KMK <--
