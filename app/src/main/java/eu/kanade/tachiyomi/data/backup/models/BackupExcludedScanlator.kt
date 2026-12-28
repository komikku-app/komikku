// KMK -->
package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import tachiyomi.domain.chapter.model.ScanlatorFilterEntry

/**
 * Excluded scanlator with the source it applies to in a merged entry. [ScanlatorFilterEntry.WILDCARD_SOURCE_ID] applies
 * to every source, and source 0 is the local source.
 */
@Serializable
data class BackupExcludedScanlator(
    @ProtoNumber(1) var scanlator: String,
    @ProtoNumber(2) var sourceId: Long = ScanlatorFilterEntry.WILDCARD_SOURCE_ID,
)
// KMK <--
