package eu.kanade.presentation.more

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mikepenz.markdown.model.State
import eu.kanade.presentation.manga.components.markdownItems
import eu.kanade.presentation.manga.components.rememberMarkdownRenderState
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Parses release notes for previews; screens parse them in `ReleaseNotesScreenModel` instead, so
 * the parsed notes survive the activity being recreated.
 */
@Composable
fun rememberReleaseNotesState(changelogInfo: String): State {
    val content = remember(changelogInfo) { changelogInfo.trimIndent() }
    val flavour = remember { GFMFlavourDescriptor() }
    return rememberMarkdownRenderState(content = content, flavour = flavour)
}

/**
 * Release notes as lazy items, followed by a button to open the release in the browser.
 */
fun LazyListScope.releaseNotesItems(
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
