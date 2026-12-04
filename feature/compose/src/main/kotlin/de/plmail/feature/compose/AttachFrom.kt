package de.plmail.feature.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.methods.Integration
import de.plmail.jmap.methods.IntegrationEntry

/**
 * Where to attach from (#176): this phone's files, or one of the connections the web composer's
 * picker offers. Opened from the attach button only when there is a connection to offer.
 */
@Composable
internal fun AttachSourceMenu(
    isOpen: Boolean,
    sources: List<Integration>,
    onDismiss: () -> Unit,
    onPhone: () -> Unit,
    onSource: (Integration) -> Unit,
) {
    DropdownMenu(expanded = isOpen, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.attach_from_phone)) },
            leadingIcon = { Icon(Icons.Outlined.PhoneAndroid, contentDescription = null) },
            onClick = onPhone,
        )

        sources.forEach { source ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.attach_from, source.name)) },
                leadingIcon = { Icon(Icons.Outlined.Cloud, contentDescription = null) },
                onClick = { onSource(source) },
            )
        }
    }
}

/**
 * One connection, folder by folder (#176): folders open, files are ticked, and Attach has the
 * server fetch every ticked file into this message — the phone downloads none of them. Ticks
 * survive moving between folders, so files from two places go in one attach.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AttachFromSheet(
    picker: AttachPicker,
    onOpenFolder: (IntegrationEntry) -> Unit,
    onUp: () -> Unit,
    onToggle: (IntegrationEntry) -> Unit,
    onLoadMore: () -> Unit,
    onAttach: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val theme = PlMailTheme.values

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = theme.colors.surface,
    ) {
        Column(modifier = Modifier.navigationBarsPadding().padding(bottom = theme.spacing.medium)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = theme.spacing.small),
            ) {
                if (picker.path.isNotEmpty()) {
                    IconButton(onClick = onUp) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.attach_from_up),
                        )
                    }
                }

                Text(
                    text = picker.path.lastOrNull()?.name ?: picker.source.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = theme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier.weight(1f)
                            .padding(
                                horizontal = theme.spacing.small,
                                vertical = theme.spacing.small,
                            ),
                )
            }

            Box(modifier = Modifier.heightIn(min = 160.dp, max = 460.dp)) {
                when {
                    picker.error != null && picker.entries.isEmpty() ->
                        Note(stringResource(R.string.attach_from_unreachable, picker.error))
                    picker.isLoading && picker.entries.isEmpty() -> Spinner()
                    picker.entries.isEmpty() -> Note(stringResource(R.string.attach_from_empty))
                    else ->
                        LazyColumn {
                            items(items = picker.entries, key = { it.id }) { entry ->
                                EntryRow(
                                    entry = entry,
                                    isChosen = entry.id in picker.chosen,
                                    onClick = {
                                        if (entry.isFolder) onOpenFolder(entry) else onToggle(entry)
                                    },
                                )
                            }

                            if (picker.nextCursor != null) {
                                item(key = "more") {
                                    if (picker.isLoading) Spinner()
                                    else
                                        TextButton(
                                            onClick = onLoadMore,
                                            modifier =
                                                Modifier.fillMaxWidth()
                                                    .padding(horizontal = theme.spacing.gutter),
                                        ) {
                                            Text(stringResource(R.string.attach_from_more))
                                        }
                                }
                            }
                        }
                }
            }

            Row(
                horizontalArrangement = Arrangement.End,
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.small),
            ) {
                Button(
                    onClick = onAttach,
                    enabled = picker.chosen.isNotEmpty() && !picker.isAttaching,
                ) {
                    if (picker.isAttaching) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier =
                                Modifier.padding(end = theme.spacing.small).heightIn(max = 18.dp),
                        )
                    }

                    Text(
                        if (picker.chosen.isEmpty()) stringResource(R.string.attach_from_attach)
                        else stringResource(R.string.attach_from_attach_count, picker.chosen.size)
                    )
                }
            }
        }
    }
}

@Composable
private fun EntryRow(entry: IntegrationEntry, isChosen: Boolean, onClick: () -> Unit) {
    val theme = PlMailTheme.values

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
        modifier =
            Modifier.fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = theme.spacing.touchTarget)
                .padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.small),
    ) {
        Icon(
            imageVector =
                if (entry.isFolder) Icons.Outlined.Folder
                else Icons.AutoMirrored.Outlined.InsertDriveFile,
            contentDescription = null,
            tint = theme.colors.inkMuted,
        )

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyLarge,
                color = theme.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.MiddleEllipsis,
            )

            entry.size
                ?.takeIf { !entry.isFolder }
                ?.let { size ->
                    Text(
                        text = humanSize(size),
                        style = MaterialTheme.typography.labelMedium,
                        color = theme.colors.inkFaint,
                    )
                }
        }

        if (!entry.isFolder) {
            Checkbox(checked = isChosen, onCheckedChange = { onClick() })
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = PlMailTheme.colors.inkMuted,
        modifier = Modifier.fillMaxWidth().padding(PlMailTheme.spacing.gutter),
    )
}

@Composable
private fun Spinner() {
    Box(
        Modifier.fillMaxWidth().padding(PlMailTheme.spacing.large),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

/** "820 KB", "1.4 MB": the size as the attachment list shows it. */
internal fun humanSize(bytes: Long): String =
    when {
        bytes < 1_000 -> "$bytes B"
        bytes < 1_000_000 -> "${(bytes + 500) / 1_000} KB"
        else -> "%.1f MB".format(java.util.Locale.ROOT, bytes / 1_000_000.0)
    }
