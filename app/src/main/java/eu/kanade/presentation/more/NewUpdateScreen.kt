package eu.kanade.presentation.more

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.mikepenz.markdown.model.State
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import tachiyomi.i18n.MR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun NewUpdateScreen(
    versionName: String,
    // KMK -->
    releaseNotes: State,
    // KMK <--
    onOpenInBrowser: () -> Unit,
    onRejectUpdate: () -> Unit,
    onAcceptUpdate: () -> Unit,
) {
    // KMK -->
    ReleaseNotesInfoScreen(
        // KMK <--
        headingText = stringResource(MR.strings.update_check_notification_update_available),
        subtitleText = stringResource(SYMR.strings.latest_, versionName),
        acceptText = stringResource(MR.strings.update_check_confirm),
        onAcceptClick = onAcceptUpdate,
        rejectText = stringResource(MR.strings.action_not_now),
        onRejectClick = onRejectUpdate,
        // KMK -->
        releaseNotes = releaseNotes,
        onOpenInBrowser = onOpenInBrowser,
        // KMK <--
    )
}

@PreviewLightDark
@Composable
private fun NewUpdateScreenPreview() {
    TachiyomiPreviewTheme {
        NewUpdateScreen(
            versionName = "v0.99.9",
            // KMK -->
            releaseNotes = rememberReleaseNotesState(
                """
                ## Yay
                Foobar

                ### More info
                - Hello
                - World
                """,
            ),
            // KMK <--
            onOpenInBrowser = {},
            onRejectUpdate = {},
            onAcceptUpdate = {},
        )
    }
}
