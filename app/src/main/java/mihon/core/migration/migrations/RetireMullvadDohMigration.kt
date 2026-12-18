package mihon.core.migration.migrations

import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.network.PREF_DOH_QUAD9
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext
import tachiyomi.core.common.util.lang.withIOContext

/**
 * Moves users off the retired Mullvad DoH provider to Quad9, which Mullvad recommends as
 * its replacement. The public Mullvad DNS service was shut down in September 2026.
 */
class RetireMullvadDohMigration : Migration {
    override val version: Float = 82f

    override suspend fun invoke(migrationContext: MigrationContext): Boolean = withIOContext {
        val networkPreferences = migrationContext.get<NetworkPreferences>() ?: return@withIOContext false
        val dohProvider = networkPreferences.dohProvider
        if (dohProvider.get() == LEGACY_PREF_DOH_MULLVAD) {
            dohProvider.set(PREF_DOH_QUAD9)
        }
        return@withIOContext true
    }

    private companion object {
        const val LEGACY_PREF_DOH_MULLVAD = 9
    }
}
