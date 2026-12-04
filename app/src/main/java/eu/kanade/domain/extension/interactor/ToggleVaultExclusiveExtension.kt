package eu.kanade.domain.extension.interactor

import tachiyomi.core.common.preference.getAndSet
import tachiyomi.domain.vault.service.VaultPreferences

class ToggleVaultExclusiveExtension(
    private val preferences: VaultPreferences,
) {
    fun await(pkgName: String, exclusive: Boolean) {
        preferences.vaultExclusiveExtensions.getAndSet { extensions ->
            if (exclusive) extensions.plus(pkgName) else extensions.minus(pkgName)
        }
    }
}
