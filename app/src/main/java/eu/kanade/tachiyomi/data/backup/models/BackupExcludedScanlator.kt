// KMK -->
package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

/**
 * Excluded scanlator with the source it applies to in a merged entry. Source 0 applies to every source.
 */
@Serializable
data class BackupExcludedScanlator(
    @ProtoNumber(1) var scanlator: String,
    @ProtoNumber(2) var sourceId: Long = 0,
)
// KMK <--
