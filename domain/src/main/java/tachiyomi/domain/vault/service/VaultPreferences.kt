package tachiyomi.domain.vault.service

import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.vault.VaultSession

/**
 * Persisted state of the private vault.
 *
 * The handoff flag is a one-shot value: it is written before the app restarts into the vault and
 * cleared as soon as the new process starts. Any other process start (killed app, crash, reboot,
 * normal relaunch) must come back to the standard library, so the vault session never survives
 * process death.
 *
 * [vaultExclusiveExtensions] is the exception to the per-profile split on purpose: the standard
 * profile must know which extensions to hide, so the set is shared by both profiles.
 */
class VaultPreferences(
    private val preferenceStore: PreferenceStore,
) {

    fun pendingEnter() = preferenceStore.getBoolean(Preference.appStateKey(KEY_PENDING_ENTER), false)

    /**
     * Extensions (package names) that only appear while the private vault is active.
     *
     * Deliberately not wrapped in [VaultSession.profileKey]: both profiles read the same set.
     */
    val vaultExclusiveExtensions: Preference<Set<String>> =
        preferenceStore.getStringSet(KEY_VAULT_EXCLUSIVE_EXTENSIONS, emptySet())

    companion object {
        const val KEY_PENDING_ENTER = "vault_pending_enter"
        const val KEY_VAULT_EXCLUSIVE_EXTENSIONS = "vault_exclusive_extensions"

        /**
         * Whether [pkgName] must be hidden from the current profile.
         */
        fun isHidden(
            pkgName: String,
            exclusive: Set<String>,
            vaultActive: Boolean = VaultSession.isActive,
        ): Boolean = !vaultActive && pkgName in exclusive
    }
}
