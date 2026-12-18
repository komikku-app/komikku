package eu.kanade.tachiyomi.ui.more

import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.parseMarkdownFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor

/**
 * Parses release notes (which can hold many releases) off the main thread.
 *
 * Kept in a screen model so the parsed notes survive the activity being recreated (like on
 * rotation): the list then has all its items on the first frame and gets its scroll position back.
 */
class ReleaseNotesScreenModel(changelogInfo: String) : ScreenModel {

    val state: StateFlow<State> = flow {
        emitAll(
            parseMarkdownFlow(
                content = changelogInfo.trimIndent(),
                flavour = GFMFlavourDescriptor(),
            ),
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(screenModelScope, SharingStarted.Eagerly, State.Loading())
}
