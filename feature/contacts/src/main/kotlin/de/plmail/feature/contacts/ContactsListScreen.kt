package de.plmail.feature.contacts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.plmail.core.designsystem.PlMailEmptyState
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.protocol.ContactId

/** The address book: a search field over every card, in name order. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContactsListScreen(
    state: ContactsUiState,
    snackbars: SnackbarHostState,
    onBack: (() -> Unit)?,
    onQuery: (String) -> Unit,
    onRetry: () -> Unit,
    onOpen: (ContactId) -> Unit,
    onNew: () -> Unit,
    onDuplicates: () -> Unit,
) {
    val theme = PlMailTheme.values
    val book = state.book

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = theme.colors.surface,
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                colors = barColors(),
                title = { Text(stringResource(R.string.contacts_title)) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                stringResource(R.string.contacts_back),
                            )
                        }
                    }
                },
                actions = {
                    if (book != null) {
                        IconButton(onClick = onDuplicates) {
                            Icon(
                                Icons.AutoMirrored.Outlined.CallMerge,
                                stringResource(R.string.contacts_duplicates),
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (book != null && (book.writable.isNotEmpty() || book.needsSyncedBook)) {
                val label = stringResource(R.string.contacts_new)

                ExtendedFloatingActionButton(
                    onClick = onNew,
                    modifier = Modifier.semantics { contentDescription = label },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text(label) },
                )
            }
        },
    ) { insets ->
        Box(modifier = Modifier.fillMaxSize().padding(insets)) {
            when {
                book == null && state.isLoading ->
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                book == null ->
                    PlMailEmptyState(
                        icon = Icons.Outlined.Contacts,
                        title = stringResource(R.string.contacts_load_failed),
                        action = {
                            TextButton(onClick = onRetry) {
                                Text(stringResource(R.string.contacts_retry))
                            }
                        },
                    )
                book.cards.isEmpty() ->
                    PlMailEmptyState(
                        icon = Icons.Outlined.Contacts,
                        title = stringResource(R.string.contacts_empty),
                        body = stringResource(R.string.contacts_empty_body),
                    )
                else ->
                    Column(modifier = Modifier.fillMaxSize()) {
                        OutlinedTextField(
                            value = state.query,
                            onValueChange = onQuery,
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.contacts_search)) },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                if (state.query.isNotEmpty()) {
                                    IconButton(onClick = { onQuery("") }) {
                                        Icon(
                                            Icons.Filled.Clear,
                                            stringResource(R.string.contacts_clear),
                                        )
                                    }
                                }
                            },
                            modifier =
                                Modifier.fillMaxWidth()
                                    .padding(
                                        horizontal = theme.spacing.gutter,
                                        vertical = theme.spacing.small,
                                    ),
                        )

                        val shown = state.shown

                        if (shown.isEmpty()) {
                            PlMailEmptyState(
                                icon = Icons.Filled.Search,
                                title =
                                    stringResource(R.string.contacts_no_match, state.query.trim()),
                            )
                        } else {
                            LazyColumn(modifier = Modifier.fillMaxSize()) {
                                items(shown, key = { it.id.value }) { card ->
                                    ContactRow(
                                        card = card,
                                        isReadOnly = !book.mayWrite(card),
                                        onClick = { onOpen(card.id) },
                                    )
                                }

                                // Room for the button over the last row.
                                item { Box(Modifier.heightIn(min = 96.dp)) }
                            }
                        }
                    }
            }
        }
    }
}

@Composable
private fun ContactRow(card: ContactCard, isReadOnly: Boolean, onClick: () -> Unit) {
    val theme = PlMailTheme.values
    val subtitle =
        listOfNotNull(
                card.company?.takeUnless { it == card.displayName },
                card.emails.firstOrNull()?.address ?: card.phones.firstOrNull()?.number,
            )
            .joinToString(" · ")

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = theme.spacing.touchTarget)
                .padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.small),
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ContactAvatar(card)

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = card.displayName.ifEmpty { stringResource(R.string.contacts_unnamed) },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = theme.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (isReadOnly) {
            Icon(
                Icons.Outlined.Lock,
                contentDescription = stringResource(R.string.contacts_read_only),
                tint = theme.colors.inkFaint,
            )
        }
    }
}
