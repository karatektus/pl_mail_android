package de.plmail.feature.contacts

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import de.plmail.core.data.ContactBook
import de.plmail.core.designsystem.PlMailEmptyState
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.methods.DuplicatePair
import de.plmail.jmap.protocol.ContactId

/**
 * The pairs the server takes for one person, with its reasons, as on the web: pick the one to keep,
 * and the other is folded into it. The snackbar after a merge offers it back.
 *
 * A pair with a card in a read-only book cannot be merged — the server refuses — so it shows
 * without the button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DuplicatesScreen(
    state: ContactsUiState,
    snackbars: SnackbarHostState,
    onBack: () -> Unit,
    onMerge: (keep: ContactId, others: List<ContactId>) -> Unit,
) {
    val theme = PlMailTheme.values
    val book = state.book
    val pairs = state.duplicates

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = theme.colors.surface,
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                colors = barColors(),
                title = { Text(stringResource(R.string.contacts_duplicates)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.contacts_back),
                        )
                    }
                },
            )
        },
    ) { insets ->
        Box(modifier = Modifier.fillMaxSize().padding(insets)) {
            val shown =
                pairs.orEmpty().mapNotNull { pair ->
                    val cards = pair.ids.mapNotNull { book?.card(it) }
                    if (cards.size == 2) pair to cards else null
                }

            when {
                pairs == null || book == null ->
                    if (state.isFindingDuplicates) {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }
                shown.isEmpty() ->
                    PlMailEmptyState(
                        icon = Icons.AutoMirrored.Outlined.CallMerge,
                        title = stringResource(R.string.contacts_duplicates_none),
                    )
                else ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(theme.spacing.medium),
                    ) {
                        items(
                            shown,
                            key = { (pair, _) -> pair.ids.joinToString("-") { it.value } },
                        ) { (pair, cards) ->
                            PairCard(pair, cards, book, onMerge)
                        }
                    }
            }
        }
    }
}

@Composable
private fun PairCard(
    pair: DuplicatePair,
    cards: List<ContactCard>,
    book: ContactBook,
    onMerge: (ContactId, List<ContactId>) -> Unit,
) {
    val theme = PlMailTheme.values
    val shape = RoundedCornerShape(theme.radii.control)
    val mergeable = cards.all { book.mayWrite(it) }
    var keep by rememberSaveable(pair.ids.toString()) { mutableStateOf(cards.first().id.value) }

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = theme.spacing.gutter)
                .border(theme.spacing.hair, theme.colors.line, shape)
                .padding(theme.spacing.medium),
        verticalArrangement = Arrangement.spacedBy(theme.spacing.small),
    ) {
        Text(
            pair.reasons.joinToString(" · ").ifEmpty {
                stringResource(R.string.contacts_duplicates_similar)
            },
            style = MaterialTheme.typography.bodySmall,
            color = theme.colors.inkMuted,
        )

        cards.forEach { card ->
            Row(
                modifier =
                    Modifier.fillMaxWidth().let {
                        if (mergeable) it.clickable { keep = card.id.value } else it
                    },
                horizontalArrangement = Arrangement.spacedBy(theme.spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (mergeable) {
                    RadioButton(
                        selected = keep == card.id.value,
                        onClick = { keep = card.id.value },
                    )
                }
                ContactAvatar(card)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        card.displayName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = theme.colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        (card.emails.map { it.address } + card.phones.map { it.number })
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = theme.colors.inkMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (mergeable) {
            FilledTonalButton(
                onClick = {
                    val kept = ContactId(keep)
                    onMerge(kept, cards.map { it.id }.filter { it != kept })
                },
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.contacts_merge))
            }
        } else {
            Text(
                stringResource(R.string.contacts_duplicates_read_only),
                style = MaterialTheme.typography.bodySmall,
                color = theme.colors.inkMuted,
            )
        }
    }
}
