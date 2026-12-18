package eu.kanade.tachiyomi.ui.libraryUpdateError

import android.app.Application
import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.core.util.addOrRemove
import eu.kanade.presentation.libraryUpdateError.components.LibraryUpdateErrorUiModel
import eu.kanade.tachiyomi.data.library.LibraryUpdateJob
import eu.kanade.tachiyomi.data.library.LibraryUpdateNotifier
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.domain.libraryUpdateError.interactor.DeleteLibraryUpdateErrors
import tachiyomi.domain.libraryUpdateError.interactor.GetLibraryUpdateErrorWithRelations
import tachiyomi.domain.libraryUpdateError.model.LibraryUpdateErrorWithRelations
import tachiyomi.domain.libraryUpdateErrorMessage.interactor.GetLibraryUpdateErrorMessages
import tachiyomi.domain.libraryUpdateErrorMessage.model.LibraryUpdateErrorMessage
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class LibraryUpdateErrorScreenModel(
    private val getLibraryUpdateErrorWithRelations: GetLibraryUpdateErrorWithRelations = Injekt.get(),
    private val getLibraryUpdateErrorMessages: GetLibraryUpdateErrorMessages = Injekt.get(),
    private val deleteLibraryUpdateErrors: DeleteLibraryUpdateErrors = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    // KMK -->
    private val startLibraryUpdate: (List<Long>) -> Boolean = { mangaIds ->
        LibraryUpdateJob.startNow(
            context = Injekt.get<Application>(),
            mangaIds = mangaIds,
            target = LibraryUpdateJob.Target.CHAPTERS,
        )
    },
    private val libraryUpdateNotifier: LibraryUpdateNotifier = LibraryUpdateNotifier(Injekt.get<Application>()),
    // KMK <--
) : StateScreenModel<LibraryUpdateErrorScreenState>(LibraryUpdateErrorScreenState()) {

    // First and last selected index in list
    private val selectedPositions: Array<Int> = arrayOf(-1, -1)
    private val selectedErrorIds: HashSet<Long> = HashSet()

    init {
        screenModelScope.launchIO {
            getLibraryUpdateErrorWithRelations.subscribeAll()
                .collectLatest { errors ->
                    // KMK -->
                    if (errors.isEmpty()) {
                        libraryUpdateNotifier.cancelUpdateErrorNotification()
                    }
                    // KMK <--
                    val errorMessages = getLibraryUpdateErrorMessages.await()
                    mutableState.update {
                        it.copy(
                            isLoading = false,
                            items = errors.toLibraryUpdateErrorItems(),
                            messages = errorMessages,
                        )
                    }
                }
        }
    }

    private fun List<LibraryUpdateErrorWithRelations>.toLibraryUpdateErrorItems(): List<LibraryUpdateErrorItem> {
        return map { error ->
            LibraryUpdateErrorItem(
                error = error,
                sourceName = sourceManager.getOrStub(error.mangaSource).name,
                selected = error.errorId in selectedErrorIds,
            )
        }
            // Sort by messageId to group errors by type, preserving last_update order within groups (from DB)
            .sortedBy { it.error.messageId }
    }

    fun toggleSelection(
        item: LibraryUpdateErrorItem,
        selected: Boolean,
        fromLongPress: Boolean = false,
    ) {
        mutableState.update { state ->
            val selectedIndex = state.items.indexOfFirst { it.error.errorId == item.error.errorId }
            if (selectedIndex < 0) return@update state
            val selectedItem = state.items[selectedIndex]
            if (selectedItem.selected == selected) return@update state

            val newItems = state.items.toMutableList().apply {
                val firstSelection = none { it.selected }
                // The list can change between two selections (reload, filter, sort), so read the first and last
                // selected index from it rather than trusting the ones stored at the last selection
                selectedPositions[0] = indexOfFirst { it.selected }
                selectedPositions[1] = indexOfLast { it.selected }
                set(selectedIndex, selectedItem.copy(selected = selected))
                selectedErrorIds.addOrRemove(item.error.errorId, selected)

                if (selected && fromLongPress) {
                    if (firstSelection) {
                        selectedPositions[0] = selectedIndex
                        selectedPositions[1] = selectedIndex
                    } else {
                        // Try to select the items in-between when possible
                        val range: IntRange
                        if (selectedIndex < selectedPositions[0]) {
                            range = selectedIndex + 1 until selectedPositions[0]
                            selectedPositions[0] = selectedIndex
                        } else if (selectedIndex > selectedPositions[1]) {
                            range = (selectedPositions[1] + 1) until selectedIndex
                            selectedPositions[1] = selectedIndex
                        } else {
                            // Just select itself
                            range = IntRange.EMPTY
                        }

                        range.forEach {
                            val inBetweenItem = get(it)
                            if (!inBetweenItem.selected) {
                                selectedErrorIds.add(inBetweenItem.error.errorId)
                                set(it, inBetweenItem.copy(selected = true))
                            }
                        }
                    }
                } else if (!fromLongPress) {
                    if (!selected) {
                        if (selectedIndex == selectedPositions[0]) {
                            selectedPositions[0] = indexOfFirst { it.selected }
                        } else if (selectedIndex == selectedPositions[1]) {
                            selectedPositions[1] = indexOfLast { it.selected }
                        }
                    } else {
                        if (selectedIndex < selectedPositions[0]) {
                            selectedPositions[0] = selectedIndex
                        } else if (selectedIndex > selectedPositions[1]) {
                            selectedPositions[1] = selectedIndex
                        }
                    }
                }
            }
            state.copy(items = newItems)
        }
    }

    fun toggleAllSelection(selected: Boolean) {
        mutableState.update { state ->
            val newItems = state.items.map {
                selectedErrorIds.addOrRemove(it.error.errorId, selected)
                it.copy(selected = selected)
            }
            selectedPositions[0] = -1
            selectedPositions[1] = -1
            state.copy(items = newItems)
        }
    }

    fun invertSelection() {
        mutableState.update { state ->
            val newItems = state.items.map {
                selectedErrorIds.addOrRemove(it.error.errorId, !it.selected)
                it.copy(selected = !it.selected)
            }
            selectedPositions[0] = -1
            selectedPositions[1] = -1
            state.copy(items = newItems)
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun deleteSelected() {
        launchIO {
            deleteLibraryUpdateErrors.delete(selectedErrorIds.toList())
            withUIContext {
                selectedErrorIds.clear()
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun delete(errorId: Long) {
        launchIO {
            deleteLibraryUpdateErrors.delete(listOf(errorId))
            withUIContext {
                selectedErrorIds.remove(errorId)
            }
        }
    }

    // KMK -->
    /**
     * Retries the failed updates for every manga currently listed in the error screen.
     * The library update job clears each error once its manga updates successfully and writes
     * back an error for manga that still fail.
     */
    fun retryAll(): Boolean {
        val mangaIds = state.value.items.map { it.error.mangaId }.distinct()
        if (mangaIds.isEmpty()) return false
        return startLibraryUpdateInBatches(mangaIds)
    }

    /**
     * Retries the failed updates for the selected manga and exits selection mode when the update
     * starts.
     */
    fun updateSelected(): Boolean {
        val mangaIds = state.value.selected.map { it.error.mangaId }.distinct()
        if (mangaIds.isEmpty()) return false
        val started = startLibraryUpdateInBatches(mangaIds)
        if (started) {
            toggleAllSelection(false)
        }
        return started
    }

    /**
     * Splits large retry ID lists so each WorkManager input payload stays below its size limit.
     */
    private fun startLibraryUpdateInBatches(mangaIds: List<Long>): Boolean {
        var started = false
        mangaIds.chunked(MAX_MANGA_IDS_PER_REQUEST).forEach { chunk ->
            if (startLibraryUpdate(chunk)) {
                started = true
            }
        }
        return started
    }
    // KMK <--

    // KMK -->
    private companion object {
        /** Keeps the LongArray WorkManager input comfortably below the 10 KB Data limit. */
        const val MAX_MANGA_IDS_PER_REQUEST = 500
    }
    // KMK <--
}

@Immutable
data class LibraryUpdateErrorScreenState(
    val isLoading: Boolean = true,
    val items: List<LibraryUpdateErrorItem> = emptyList(),
    val messages: List<LibraryUpdateErrorMessage> = emptyList(),
) {

    val selected = items.filter { it.selected }
    val selectionMode = selected.isNotEmpty()

    fun getUiModel(): List<LibraryUpdateErrorUiModel> {
        val uiModels = mutableListOf<LibraryUpdateErrorUiModel>()
        val errorMap = items.groupBy { it.error.messageId }
        errorMap.forEach { (messageId, errors) ->
            val message = messages.find { it.id == messageId }
            uiModels.add(LibraryUpdateErrorUiModel.Header(message!!.message, errors.size))
            uiModels.addAll(errors.map { LibraryUpdateErrorUiModel.Item(it) })
        }
        return uiModels
    }
}

@Immutable
data class LibraryUpdateErrorItem(
    val error: LibraryUpdateErrorWithRelations,
    val sourceName: String,
    val selected: Boolean,
) {
    val mangaCover = MangaCover(
        mangaId = error.mangaId,
        sourceId = error.mangaSource,
        isMangaFavorite = error.favorite,
        ogUrl = error.mangaThumbnail,
        lastModified = error.coverLastModified,
    )
}
