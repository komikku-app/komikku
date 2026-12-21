// KMK -->
package eu.kanade.tachiyomi.data.backup

import android.content.Context
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.backup.create.BackupCreateJob
import eu.kanade.tachiyomi.data.backup.create.creators.PreferenceBackupCreator
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.restore.restorers.PreferenceRestorer
import eu.kanade.tachiyomi.data.library.LibraryUpdateJob
import eu.kanade.tachiyomi.data.sync.service.SyncData
import eu.kanade.tachiyomi.data.sync.service.SyncService
import eu.kanade.tachiyomi.data.updater.AppUpdateJob
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.PreferenceStore

/** The saved Discord accounts contain login tokens, so they may only be stored under the private key. */
class DiscordAccountsBackupTest {

    private val legacy = preference("discord_accounts", "legacy")
    private val private = preference("__PRIVATE_discord_accounts", "private")
    private val moved = preference("__PRIVATE_discord_accounts", "legacy")
    private val other = preference("other", "value")

    @AfterEach
    fun tearDown() = unmockkAll()

    @Test
    fun `backup without private settings leaves the accounts out`() {
        createBackup(listOf(private, other), includePrivate = false) shouldBe listOf(other)
        // Not migrated yet
        createBackup(listOf(legacy, other), includePrivate = false) shouldBe listOf(other)
    }

    @Test
    fun `backup with private settings has the accounts under the private key`() {
        createBackup(listOf(private, other), includePrivate = true) shouldContainExactlyInAnyOrder
            listOf(private, other)
        createBackup(listOf(legacy, other), includePrivate = true) shouldContainExactlyInAnyOrder
            listOf(moved, other)
    }

    @Test
    fun `restoring an old backup stores the accounts under the private key`() = runTest {
        restoreBackup(listOf(legacy, other)) shouldBe mapOf(
            "__PRIVATE_discord_accounts" to "legacy",
            "other" to "value",
        )
    }

    @Test
    fun `restoring a backup with both keys keeps the private one`() = runTest {
        restoreBackup(listOf(private, legacy)) shouldBe mapOf("__PRIVATE_discord_accounts" to "private")
    }

    @Test
    fun `sync moves remote accounts to the private key`() {
        sync(local = listOf(other), remote = listOf(legacy), includePrivate = true) shouldContainExactlyInAnyOrder
            listOf(other, moved)
    }

    @Test
    fun `sync without private settings removes the old remote accounts`() {
        sync(local = listOf(other), remote = listOf(legacy), includePrivate = false) shouldBe listOf(other)
    }

    private fun createBackup(preferences: List<BackupPreference>, includePrivate: Boolean): List<BackupPreference> {
        val preferenceStore = mockk<PreferenceStore> {
            every { getAll() } returns preferences.associate { it.key to (it.value as StringPreferenceValue).value }
        }
        return PreferenceBackupCreator(mockk(), preferenceStore).createApp(includePrivate)
    }

    private suspend fun restoreBackup(preferences: List<BackupPreference>): Map<String, String> {
        mockkObject(LibraryUpdateJob.Companion, BackupCreateJob.Companion, AppUpdateJob.Companion)
        every { LibraryUpdateJob.setupTask(any(), any()) } just runs
        every { BackupCreateJob.setupTask(any(), any()) } just runs
        every { AppUpdateJob.setupTask(any()) } just runs

        val strings = mutableMapOf<String, InMemoryPreference<String>>()
        val preferenceStore = mockk<PreferenceStore> {
            every { getAll() } returns emptyMap<String, Any>()
            every { getString(any(), any()) } answers {
                strings.getOrPut(firstArg()) { InMemoryPreference(firstArg(), null, secondArg()) }
            }
        }
        PreferenceRestorer(mockk(), mockk(), preferenceStore).restoreApp(preferences, null)
        return strings.filterValues { it.isSet() }.mapValues { it.value.get() }
    }

    private fun sync(
        local: List<BackupPreference>,
        remote: List<BackupPreference>,
        includePrivate: Boolean,
    ): List<BackupPreference> {
        val syncPreferences = mockk<SyncPreferences> {
            every { getSyncSettings() } returns SyncSettings(privateSettings = includePrivate)
            every { uniqueDeviceID() } returns "device"
        }
        return TestSyncService(mockk(), syncPreferences).merge(local, remote)
    }

    private fun preference(key: String, value: String) = BackupPreference(key, StringPreferenceValue(value))

    private class TestSyncService(
        context: Context,
        syncPreferences: SyncPreferences,
    ) : SyncService(context, Json, syncPreferences) {
        override suspend fun doSync(syncData: SyncData): Backup? = null

        fun merge(local: List<BackupPreference>, remote: List<BackupPreference>): List<BackupPreference> {
            return mergeSyncData(
                SyncData(backup = Backup(backupManga = emptyList(), backupPreferences = local)),
                SyncData(backup = Backup(backupManga = emptyList(), backupPreferences = remote)),
            ).backup!!.backupPreferences
        }
    }
}
// KMK <--
