package tachiyomi.domain.manga.model

import eu.kanade.tachiyomi.source.model.SManga

// KMK -->
/**
 * Whether this manga status means the series will not receive new chapters, so the
 * "skip entries with Completed status" Smart Update restriction should skip it as well.
 */
fun Long.isCompletedOrCancelled(): Boolean =
    this == SManga.COMPLETED.toLong() || this == SManga.CANCELLED.toLong()
// KMK <--
