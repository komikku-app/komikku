package eu.kanade.presentation.more

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.rememberMarkdownState
import eu.kanade.presentation.manga.components.markdownItems
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LazyInfoScreen

/**
 * An info screen showing release notes (which can hold many releases) as lazy items, followed by a
 * button to open the release in the browser.
 *
 * @param releaseNotes the parsed notes, from `ReleaseNotesScreenModel`, which parses them off the
 * main thread and keeps them when the activity is recreated.
 */
@Composable
fun ReleaseNotesInfoScreen(
    headingText: String,
    subtitleText: String,
    acceptText: String,
    onAcceptClick: () -> Unit,
    releaseNotes: State,
    onOpenInBrowser: () -> Unit,
    rejectText: String? = null,
    onRejectClick: (() -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    // The notes load after the first frame when the app process was restored, so the saved
    // scroll position waits for them instead of being clamped to the few items shown while loading
    val loadingListState = remember { LazyListState() }

    LazyInfoScreen(
        icon = Icons.Outlined.NewReleases,
        headingText = headingText,
        subtitleText = subtitleText,
        acceptText = acceptText,
        onAcceptClick = onAcceptClick,
        rejectText = rejectText,
        onRejectClick = onRejectClick,
        listState = if (releaseNotes is State.Loading) loadingListState else listState,
    ) {
        releaseNotesItems(
            state = releaseNotes,
            onOpenInBrowser = onOpenInBrowser,
        )
    }
}

/**
 * Parses release notes for previews, where it's done right away.
 */
@Composable
fun rememberReleaseNotesState(changelogInfo: String): State {
    val content = remember(changelogInfo) { changelogInfo.trimIndent() }
    val flavour = remember { GFMFlavourDescriptor() }
    val markdownState = rememberMarkdownState(content = content, flavour = flavour)
    val state by markdownState.state.collectAsState()
    return state
}

private fun LazyListScope.releaseNotesItems(
    state: State,
    onOpenInBrowser: () -> Unit,
) {
    item(key = "release_notes_top") {
        Spacer(modifier = Modifier.height(MaterialTheme.padding.large))
    }

    if (state is State.Loading) {
        item(key = "release_notes_loading") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = MaterialTheme.padding.large),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }
        // The button would jump to the end of the notes once they're parsed
        return
    }

    markdownItems(state = state)

    item(key = "release_notes_open_in_browser") {
        TextButton(
            onClick = onOpenInBrowser,
            modifier = Modifier.padding(
                top = MaterialTheme.padding.small,
                bottom = MaterialTheme.padding.large,
            ),
        ) {
            Text(text = stringResource(MR.strings.update_check_open))
            Spacer(modifier = Modifier.width(MaterialTheme.padding.extraSmall))
            Icon(imageVector = Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
        }
    }
}
