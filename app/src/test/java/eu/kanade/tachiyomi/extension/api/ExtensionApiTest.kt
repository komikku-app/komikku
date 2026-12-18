package eu.kanade.tachiyomi.extension.api

import android.content.Context
import eu.kanade.domain.extension.interactor.RefreshExtensionStores
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import mihon.domain.extension.model.ChangedExtensionStore
import mihon.domain.extension.model.ExtensionStore
import mihon.domain.extension.model.FetchedExtensions
import mihon.domain.extension.repository.ExtensionStoreRepository
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class ExtensionApiTest {

    private val repository = mockk<ExtensionStoreRepository>()
    private val refreshExtensionStores = mockk<RefreshExtensionStores>()
    private val extensionManager = mockk<ExtensionManager>(relaxUnitFun = true)
    private val sourcePreferences = mockk<SourcePreferences> {
        every { disabledRepos } returns InMemoryPreference("disabled_repos", null, emptySet())
        every { enableSourceBlacklist } returns InMemoryPreference("blacklist", null, true)
    }
    private val context = mockk<Context>()

    private lateinit var previousInjekt: InjektScope

    @BeforeEach
    fun setUp() {
        previousInjekt = Injekt
        Injekt = InjektScope(DefaultRegistrar()).apply {
            addSingleton(repository)
            addSingleton(refreshExtensionStores)
            addSingleton(extensionManager)
            addSingleton(sourcePreferences)
        }
        // Reading the installed extensions needs the package manager; none are installed here.
        mockkObject(ExtensionLoader)
        every { ExtensionLoader.loadExtensions(any()) } returns emptyList()
        coEvery { refreshExtensionStores() } returns emptyList()
        coEvery { repository.fetchExtensions(any()) } returns FetchedExtensions()
    }

    @AfterEach
    fun tearDown() {
        unmockkObject(ExtensionLoader)
        Injekt = previousInjekt
    }

    @Test
    fun `every check fetches the extension list, however recent the last one`() = runTest {
        val api = ExtensionApi()

        api.checkForUpdates(context)
        api.checkForUpdates(context)

        coVerify(exactly = 2) { refreshExtensionStores() }
        coVerify(exactly = 2) { repository.fetchExtensions(any()) }
    }

    @Test
    fun `stores changed by the refresh and by the fetch are both reported`() = runTest {
        val refreshed = ChangedExtensionStore(store("https://example.org/a.pb"), servedName = "A")
        val fetched = ChangedExtensionStore(store("https://example.org/b.pb"), servedName = "B")
        coEvery { refreshExtensionStores() } returns listOf(refreshed)
        coEvery { repository.fetchExtensions(any()) } returns FetchedExtensions(changedStores = listOf(fetched))

        ExtensionApi().checkForUpdates(context)

        coVerify { extensionManager.warnAboutChangedStores(listOf(refreshed, fetched)) }
    }

    private fun store(indexUrl: String) = ExtensionStore(
        indexUrl = indexUrl,
        name = indexUrl,
        badgeLabel = indexUrl,
        signingKey = "key",
        contact = ExtensionStore.Contact(website = indexUrl, discord = null),
        isLegacy = false,
        extensionListUrl = null,
    )
}
