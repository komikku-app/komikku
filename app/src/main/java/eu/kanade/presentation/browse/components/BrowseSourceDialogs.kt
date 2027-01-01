package eu.kanade.presentation.browse.components

// KMK -->
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.ImmutableList
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.EXHSavedSearch
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.i18n.stringResource
// KMK <--

@Composable
fun RemoveMangaDialog(
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
    mangaToRemove: Manga,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismissRequest()
                    onConfirm()
                },
            ) {
                Text(text = stringResource(MR.strings.action_remove))
            }
        },
        title = {
            Text(text = stringResource(MR.strings.are_you_sure))
        },
        text = {
            Text(text = stringResource(MR.strings.remove_manga, mangaToRemove.title))
        },
    )
}

@Composable
fun SavedSearchDeleteDialog(
    onDismissRequest: () -> Unit,
    name: String,
    deleteSavedSearch: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    deleteSavedSearch()
                    onDismissRequest()
                },
            ) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
        title = {
            Text(text = stringResource(SYMR.strings.save_search_delete))
        },
        text = {
            Text(text = stringResource(SYMR.strings.save_search_delete_message, name))
        },
    )
}

@Composable
fun SavedSearchCreateDialog(
    onDismissRequest: () -> Unit,
    // KMK -->
    currentSavedSearches: ImmutableList<EXHSavedSearch>,
    initialSelectedId: Long? = null,
    saveSearch: (name: String, savedSearchId: Long?) -> Unit,
    // KMK <--
) {
    // KMK -->
    var isCreateNew by rememberSaveable {
        mutableStateOf(initialSelectedId == null)
    }
    var selectedSearchId by rememberSaveable {
        mutableStateOf(initialSelectedId)
    }
    val selectedSearch = currentSavedSearches.find { it.id == selectedSearchId }

    LaunchedEffect(currentSavedSearches) {
        if (currentSavedSearches.isNotEmpty()) {
            if (!isCreateNew) {
                if (selectedSearchId == null || currentSavedSearches.none { it.id == selectedSearchId }) {
                    selectedSearchId = initialSelectedId?.takeIf { id -> currentSavedSearches.any { it.id == id } }
                        ?: currentSavedSearches.firstOrNull()?.id
                    if (selectedSearchId == null) {
                        isCreateNew = true
                    }
                }
            }
        }
    }
    // KMK <--
    var textFieldValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        // KMK -->
        mutableStateOf(TextFieldValue(selectedSearch?.name ?: ""))
        // KMK <--
    }
    // KMK -->
    LaunchedEffect(selectedSearch) {
        if (!isCreateNew && selectedSearch != null && textFieldValue.text.isEmpty()) {
            textFieldValue = TextFieldValue(selectedSearch.name)
        }
    }
    var isDropdownExpanded by remember { mutableStateOf(false) }
    // KMK <--
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(SYMR.strings.save_search)) },
        text = {
            // KMK -->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (currentSavedSearches.isNotEmpty()) {
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        SegmentedButton(
                            selected = isCreateNew,
                            onClick = {
                                isCreateNew = true
                                selectedSearchId = null
                                textFieldValue = TextFieldValue("")
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        ) {
                            Text(
                                text = stringResource(KMR.strings.save_search_as_new),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        SegmentedButton(
                            selected = !isCreateNew,
                            onClick = {
                                isCreateNew = false
                                val defaultSearch = currentSavedSearches.find { it.id == initialSelectedId }
                                    ?: currentSavedSearches.firstOrNull()
                                selectedSearchId = defaultSearch?.id
                                textFieldValue = TextFieldValue(defaultSearch?.name ?: "")
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        ) {
                            Text(
                                text = stringResource(KMR.strings.save_search_overwrite),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (!isCreateNew) {
                        ExposedDropdownMenuBox(
                            expanded = isDropdownExpanded,
                            onExpandedChange = { isDropdownExpanded = !isDropdownExpanded },
                        ) {
                            OutlinedTextField(
                                value = selectedSearch?.name ?: "",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(text = stringResource(KMR.strings.save_search_select_target)) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isDropdownExpanded) },
                                colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                            )
                            ExposedDropdownMenu(
                                expanded = isDropdownExpanded,
                                onDismissRequest = { isDropdownExpanded = false },
                            ) {
                                currentSavedSearches.forEach { search ->
                                    DropdownMenuItem(
                                        text = { Text(text = search.name) },
                                        onClick = {
                                            selectedSearchId = search.id
                                            textFieldValue = TextFieldValue(search.name)
                                            isDropdownExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = textFieldValue,
                    onValueChange = { textFieldValue = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(text = stringResource(SYMR.strings.save_search_hint))
                    },
                    placeholder = {
                        Text(text = stringResource(SYMR.strings.save_search_hint))
                    },
                )

                if (!isCreateNew && selectedSearch != null) {
                    Text(
                        text = stringResource(KMR.strings.save_search_overwrite_info, selectedSearch.name),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // KMK <--
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = true,
        ),
        confirmButton = {
            TextButton(
                onClick = {
                    val searchName = textFieldValue.text.trim()
                    // KMK -->
                    val duplicateExists = currentSavedSearches.any {
                        it.name.equals(searchName, ignoreCase = true) && (isCreateNew || it.id != selectedSearchId)
                    }
                    if (searchName.isNotBlank() && !duplicateExists) {
                        saveSearch(searchName, if (isCreateNew) null else selectedSearchId)
                        // KMK <--
                        onDismissRequest()
                    } else {
                        context.toast(SYMR.strings.save_search_invalid_name)
                    }
                },
            ) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
    )
}
