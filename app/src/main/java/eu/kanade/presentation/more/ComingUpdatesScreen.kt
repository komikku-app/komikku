package eu.kanade.presentation.more

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.mikepenz.markdown.model.State
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LazyInfoScreen

@Composable
fun ComingUpdatesScreen(
    versionName: String,
    releaseNotes: State,
    onOpenInBrowser: () -> Unit,
    onRejectUpdate: () -> Unit,
    onAcceptUpdate: () -> Unit,
) {
    LazyInfoScreen(
        icon = Icons.Outlined.NewReleases,
        headingText = stringResource(KMR.strings.update_check_notification_preview_available),
        subtitleText = stringResource(SYMR.strings.latest_, versionName),
        acceptText = stringResource(KMR.strings.update_check_try_now),
        onAcceptClick = onAcceptUpdate,
        rejectText = stringResource(MR.strings.action_not_now),
        onRejectClick = onRejectUpdate,
    ) {
        releaseNotesItems(
            state = releaseNotes,
            onOpenInBrowser = onOpenInBrowser,
        )
    }
}

@PreviewLightDark
@Composable
private fun ComingUpdatesScreenPreview() {
    TachiyomiPreviewTheme {
        ComingUpdatesScreen(
            versionName = "v0.99.9",
            releaseNotes = rememberReleaseNotesState(
                """
                ## Yay
                Foobar

                ### More info
                [komikku-app/komikku@23d862d17...48fb4a2e6](https://github.com/komikku-app/komikku/compare/23d862d17...48fb4a2e6)
                - Hello ([@cuong-tran](@https://github.com/cuong-tran))
                - World
                """,
            ),
            onOpenInBrowser = {},
            onRejectUpdate = {},
            onAcceptUpdate = {},
        )
    }
}
