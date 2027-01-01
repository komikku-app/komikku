package eu.kanade.presentation.manga.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.DisabledByDefault
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import eu.kanade.tachiyomi.util.chapter.scanlatorLabel
import kotlinx.collections.immutable.ImmutableSet
import tachiyomi.domain.chapter.model.ScanlatorFilterEntry
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun ScanlatorFilterDialog(
    // KMK -->
    availableScanlators: ImmutableSet<ScanlatorFilterEntry>,
    excludedScanlators: ImmutableSet<ScanlatorFilterEntry>,
    sourceNames: Map<Long, String>,
    // KMK <--
    onDismissRequest: () -> Unit,
    // KMK -->
    onConfirm: (Set<ScanlatorFilterEntry>) -> Unit,
    // KMK <--
) {
    // KMK -->
    val sortedAvailableScanlators = remember(availableScanlators, sourceNames) {
        sortScanlators(availableScanlators, sourceNames)
    }
    val mutableExcludedScanlators = remember(availableScanlators, excludedScanlators) {
        normalizeExcludedScanlators(availableScanlators, excludedScanlators).toMutableStateList()
    }
    // KMK <--
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(MR.strings.exclude_scanlators)) },
        text = textFunc@{
            if (sortedAvailableScanlators.isEmpty()) {
                Text(text = stringResource(MR.strings.no_scanlators_found))
                return@textFunc
            }
            Box {
                val state = rememberLazyListState()
                LazyColumn(state = state) {
                    // KMK -->
                    items(
                        items = sortedAvailableScanlators,
                        contentType = { "item" },
                        key = { "${it.sourceId}:${it.scanlator}" },
                    ) { entry ->
                        val isExcluded = mutableExcludedScanlators.contains(entry)
                        // KMK <--
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clickable {
                                    // KMK -->
                                    if (isExcluded) {
                                        mutableExcludedScanlators.remove(entry)
                                    } else {
                                        mutableExcludedScanlators.add(entry)
                                    }
                                    // KMK <--
                                }
                                .minimumInteractiveComponentSize()
                                .clip(MaterialTheme.shapes.small)
                                .fillMaxWidth()
                                .padding(horizontal = MaterialTheme.padding.small),
                        ) {
                            Icon(
                                imageVector = if (isExcluded) {
                                    Icons.Rounded.DisabledByDefault
                                } else {
                                    Icons.Rounded.CheckBoxOutlineBlank
                                },
                                tint = if (isExcluded) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    LocalContentColor.current
                                },
                                contentDescription = null,
                            )
                            Text(
                                // KMK -->
                                text = entry.filterLabel(sourceNames),
                                // KMK <--
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = 24.dp),
                            )
                        }
                    }
                }
                if (state.canScrollBackward) HorizontalDivider(modifier = Modifier.align(Alignment.TopCenter))
                if (state.canScrollForward) HorizontalDivider(modifier = Modifier.align(Alignment.BottomCenter))
            }
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = true,
        ),
        confirmButton = {
            if (sortedAvailableScanlators.isEmpty()) {
                TextButton(onClick = onDismissRequest) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
            } else {
                FlowRow {
                    if (mutableExcludedScanlators.isEmpty()) {
                        TextButton(onClick = { mutableExcludedScanlators.addAll(availableScanlators) }) {
                            Text(text = stringResource(MR.strings.action_select_all))
                        }
                    } else {
                        TextButton(onClick = mutableExcludedScanlators::clear) {
                            Text(text = stringResource(MR.strings.action_reset))
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismissRequest) {
                        Text(text = stringResource(MR.strings.action_cancel))
                    }
                    TextButton(
                        onClick = {
                            // KMK -->
                            onConfirm(
                                preserveWildcardExclusions(
                                    mutableExcludedScanlators.toSet(),
                                    availableScanlators,
                                    excludedScanlators,
                                ),
                            )
                            // KMK <--
                            onDismissRequest()
                        },
                    ) {
                        Text(text = stringResource(MR.strings.action_ok))
                    }
                }
            }
        },
    )
}

// KMK -->
private fun ScanlatorFilterEntry.filterLabel(sourceNames: Map<Long, String>): String {
    return scanlatorLabel(
        sourceNames[sourceId],
        scanlator,
        showSource = sourceId != ScanlatorFilterEntry.WILDCARD_SOURCE_ID,
    ) ?: scanlator
}

private fun sortScanlators(
    scanlators: ImmutableSet<ScanlatorFilterEntry>,
    sourceNames: Map<Long, String>,
): List<ScanlatorFilterEntry> {
    return scanlators.sortedWith(
        compareBy<ScanlatorFilterEntry> { it.filterLabel(sourceNames).lowercase() }
            .thenBy { it.scanlator.lowercase() }
            .thenBy { it.sourceId },
    )
}

// Replace old wildcard exclusions with the available entries they cover. Keep exclusions that no longer match an
// available entry so they stay saved for when that scanlator returns.
private fun normalizeExcludedScanlators(
    availableScanlators: ImmutableSet<ScanlatorFilterEntry>,
    excludedScanlators: ImmutableSet<ScanlatorFilterEntry>,
): List<ScanlatorFilterEntry> {
    return excludedScanlators.flatMap { excluded ->
        availableScanlators.filter { it.isExcludedBy(excluded) }.ifEmpty { listOf(excluded) }
    }.distinct()
}

// Keep an old wildcard exclusion as a wildcard when every available entry it covers is still selected, so it also
// covers sources added later.
private fun preserveWildcardExclusions(
    selected: Set<ScanlatorFilterEntry>,
    available: ImmutableSet<ScanlatorFilterEntry>,
    originalExcluded: ImmutableSet<ScanlatorFilterEntry>,
): Set<ScanlatorFilterEntry> {
    val wildcards = originalExcluded.filter { it.sourceId == ScanlatorFilterEntry.WILDCARD_SOURCE_ID }
    if (wildcards.isEmpty()) return selected

    val result = selected.toMutableSet()
    for (wildcard in wildcards) {
        val covered = available.filter { it.isExcludedBy(wildcard) }
        if (covered.isNotEmpty() && covered.all { it in result }) {
            result.removeAll { it.scanlator == wildcard.scanlator }
            result.add(wildcard)
        }
    }
    return result
}
// KMK <--
