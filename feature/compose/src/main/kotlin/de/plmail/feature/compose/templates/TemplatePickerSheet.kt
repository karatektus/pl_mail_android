package de.plmail.feature.compose.templates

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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.feature.compose.R
import de.plmail.feature.compose.TemplatePicker
import de.plmail.jmap.methods.Template

/**
 * Insert template: the templates of the account this message is written from, then the top level,
 * then everything else, narrowed by name as the user types. Each row shows the subject and the
 * start of the text with its variables by name, so two templates called alike can be told apart.
 *
 * "Save this message as a template" sits at the foot, as on the web.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatePickerSheet(
    picker: TemplatePicker,
    accountId: String?,
    onPick: (Template) -> Unit,
    onSaveMessage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val theme = PlMailTheme.values
    val labels = templateLabels()
    var query by rememberSaveable { mutableStateOf("") }
    val library = picker.library
    val shown =
        remember(library, accountId, query) { library?.forPicker(accountId, query).orEmpty() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = theme.colors.surface,
    ) {
        Column(modifier = Modifier.navigationBarsPadding().padding(bottom = theme.spacing.large)) {
            Text(
                text = stringResource(R.string.template_insert),
                style = MaterialTheme.typography.titleMedium,
                color = theme.colors.ink,
                modifier =
                    Modifier.padding(
                        horizontal = theme.spacing.gutter,
                        vertical = theme.spacing.small,
                    ),
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.template_search)) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = theme.spacing.gutter),
            )

            when {
                picker.isFailed -> Message(stringResource(R.string.template_load_failed))
                library == null || picker.isInserting ->
                    Box(
                        Modifier.fillMaxWidth().padding(theme.spacing.large),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                library.templates.isEmpty() -> Message(stringResource(R.string.template_none))
                shown.isEmpty() -> Message(stringResource(R.string.template_no_match))
                else ->
                    LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                        items(items = shown, key = { it.id }) { template ->
                            Column(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .clickable { onPick(template) }
                                        .heightIn(min = theme.spacing.touchTarget)
                                        .padding(
                                            horizontal = theme.spacing.gutter,
                                            vertical = theme.spacing.small,
                                        )
                            ) {
                                Text(
                                    text = template.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = theme.colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )

                                val preview =
                                    listOfNotNull(
                                            template.subject
                                                ?.takeIf { it.isNotBlank() }
                                                ?.let(labels::preview),
                                            labels.preview(template.htmlBody),
                                        )
                                        .joinToString(" — ")

                                Text(
                                    text = preview,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = theme.colors.inkMuted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
            }

            HorizontalDivider()

            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .clickable(onClick = onSaveMessage)
                        .heightIn(min = theme.spacing.touchTarget)
                        .padding(horizontal = theme.spacing.gutter),
                horizontalArrangement = Arrangement.spacedBy(theme.spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.BookmarkAdd, contentDescription = null)
                Text(stringResource(R.string.template_save_message), color = theme.colors.ink)
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    val theme = PlMailTheme.values

    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = theme.colors.inkMuted,
        modifier =
            Modifier.padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.medium),
    )
}
