package de.plmail.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import de.plmail.core.data.SkipReason
import de.plmail.core.database.StoreKey
import de.plmail.core.designsystem.PlMailDivider
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.mail.MailboxRole
import de.plmail.jmap.search.SearchQuery
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Search.
 *
 * The query language is Gmail's, parsed on this device and compiled to a JMAP filter. The chip row
 * under the field (#205) is two things at once: a way to write the common operators without knowing
 * them, and a readout of the string — a chip is on because the *query* asks for it, whether it was
 * tapped or typed. Someone who learns the syntax and someone who never does are using the same
 * feature, and the string is still the only thing that is searched.
 *
 * Three states below the chips: nothing typed shows the recent searches; a query being typed shows
 * ways to finish it (the query itself, people, earlier searches); a query asked shows results.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onOpenThread: (accountKey: String, threadId: String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Shows a result's attachments: the one called `name`, or all of them. `:app` answers it with
     * the mail module's sheet, which this one cannot see.
     */
    onFiles: (accountKey: String, threadId: String, name: String?) -> Unit = { _, _, _ -> },
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snippets by viewModel.snippets.collectAsStateWithLifecycle()
    val skipped by viewModel.skipped.collectAsStateWithLifecycle()
    val results = viewModel.results.collectAsLazyPagingItems()

    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // The field keeps its own cursor; the view model only knows the text. A
    // query written by a chip or a suggestion arrives as new text, and the
    // cursor goes to its end so typing carries on after it -- `from:` is
    // written precisely so a name can be typed into it.
    var field by remember { mutableStateOf(TextFieldValue(state.query)) }
    if (field.text != state.query) {
        field = TextFieldValue(state.query, TextRange(state.query.length))
    }

    // The keyboard opens with the screen: arriving at search and having to tap
    // the box is a wasted step, and this screen has exactly one purpose. Not when
    // it comes back from a result with its query still in it (#290): then the
    // results are what is being returned to, and a keyboard would cover them.
    LaunchedEffect(Unit) { if (state.query.isEmpty()) focus.requestFocus() }

    // Where the results were scrolled to, kept by the view model while a result
    // is open, so coming back lands on the row that was left rather than the top.
    val listState =
        rememberLazyListState(viewModel.resultsScroll.first, viewModel.resultsScroll.second)

    // Paging owns loading state; asking it rather than tracking a second copy is
    // what keeps the empty state from appearing for a moment mid-load.
    val isSettled = results.loadState.refresh !is LoadState.Loading

    LaunchedEffect(results.itemCount, isSettled, state.query) {
        if (isSettled && results.itemCount == 0) viewModel.onEmptyResults()
    }

    val leave = {
        viewModel.onLeave()
        onBack()
    }

    Scaffold(
        modifier = modifier,
        containerColor = PlMailTheme.colors.surface,
        topBar = {
            TopAppBar(
                title = {
                    SearchField(
                        value = field,
                        onValueChange = { next ->
                            field = next
                            if (next.text != state.query) viewModel.onQueryTyped(next.text)
                        },
                        onSearch = {
                            viewModel.onSubmit()
                            keyboard?.hide()
                        },
                        onClear = {
                            viewModel.onQueryTyped("")
                            focus.requestFocus()
                        },
                        modifier = Modifier.focusRequester(focus),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = leave) {
                        Icon(
                            Icons.AutoMirrored.Default.ArrowBack,
                            contentDescription = stringResource(R.string.search_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            FilterChipRow(
                query = state.parsed,
                // A chip that makes a whole query puts the keyboard away, so
                // the results it asked for are not half under it. `from:` is
                // the exception: it is written for a name to be typed into.
                onTap = { filter ->
                    viewModel.onFilterTapped(filter)
                    if (filter == QuickFilter.FROM) focus.requestFocus() else keyboard?.hide()
                },
                onRemove = { filter ->
                    viewModel.onFilterRemoved(filter)
                    keyboard?.hide()
                },
                onRemoveOperator = { operator ->
                    viewModel.onOperatorRemoved(operator)
                    keyboard?.hide()
                },
                onDate = { range ->
                    viewModel.onDateChosen(range)
                    keyboard?.hide()
                },
                onFolder = { role ->
                    viewModel.onFolderChosen(role)
                    keyboard?.hide()
                },
            )

            PlMailDivider()

            Notes(
                state = state,
                skipped =
                    skipped.filter { it.reason == SkipReason.NoSuchMailbox }.map { it.accountKey },
            )

            when {
                state.query.isBlank() ->
                    RecentSearches(
                        recent = state.recent,
                        onChoose = {
                            viewModel.onRecentChosen(it)
                            keyboard?.hide()
                        },
                        onForget = viewModel::onForgetRecent,
                        onClearAll = viewModel::onClearRecents,
                    )

                state.isEditing ->
                    Suggestions(
                        query = state.query,
                        people = state.people,
                        recent = state.matchingRecent,
                        onSearch = {
                            viewModel.onSubmit()
                            keyboard?.hide()
                        },
                        onPerson = {
                            viewModel.onPersonChosen(it)
                            keyboard?.hide()
                        },
                        onRecent = {
                            viewModel.onRecentChosen(it)
                            keyboard?.hide()
                        },
                        onEditRecent = viewModel::onQueryTyped,
                    )

                results.loadState.refresh is LoadState.Loading ->
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }

                results.itemCount == 0 ->
                    if (state.emptyReason == EmptyReason.NoMatches) {
                        Text(
                            text = stringResource(R.string.search_empty_no_matches),
                            style = MaterialTheme.typography.bodyLarge,
                            color = PlMailTheme.colors.inkMuted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(PlMailTheme.spacing.xLarge),
                        )
                    }

                else ->
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        items(count = results.itemCount) { index ->
                            val thread = results[index] ?: return@items

                            SearchResultRow(
                                thread = thread,
                                snippet =
                                    snippets[
                                        StoreKey.objectKey(thread.accountKey, thread.threadId)],
                                onClick = {
                                    viewModel.resultsScroll =
                                        listState.firstVisibleItemIndex to
                                            listState.firstVisibleItemScrollOffset
                                    onOpenThread(thread.accountKey, thread.threadId)
                                },
                                onFiles = { name ->
                                    onFiles(thread.accountKey, thread.threadId, name)
                                },
                            )

                            // Between rows, never after the last one. A
                            // hairline with nothing under it implies another
                            // result is coming, so a search that found three
                            // things looked like one that had stopped loading.
                            if (index < results.itemCount - 1) {
                                PlMailDivider(startIndent = 72.dp)
                            }
                        }
                    }
            }
        }
    }
}

/**
 * The query box, drawn as a rounded field inside the app bar.
 *
 * A [BasicTextField] rather than Material's, because the bar is already the container: Material's
 * field brings its own box and indicator and a minimum height that does not fit the bar.
 */
@Composable
private fun SearchField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PlMailTheme.colors

    Row(
        modifier =
            Modifier.padding(end = PlMailTheme.spacing.small)
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .background(colors.fieldSurface, RoundedCornerShape(percent = 50))
                .padding(start = PlMailTheme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small),
    ) {
        Icon(
            Icons.Default.Search,
            contentDescription = null,
            tint = colors.inkMuted,
            modifier = Modifier.size(20.dp),
        )

        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.text.isEmpty()) {
                Text(
                    text = stringResource(R.string.search_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.fieldPlaceholder,
                    maxLines = 1,
                )
            }

            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                // 16sp at least, as everywhere a field is typed into on a phone.
                textStyle =
                    MaterialTheme.typography.bodyLarge.copy(color = colors.ink, fontSize = 16.sp),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = modifier.fillMaxWidth(),
            )
        }

        if (value.text.isNotEmpty()) {
            IconButton(onClick = onClear) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(R.string.search_clear),
                    tint = colors.inkMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Spacer(modifier = Modifier.width(PlMailTheme.spacing.small))
        }
    }
}

/**
 * The quick filters, then a read-back chip for every operator the query has that no quick filter
 * covers (`to:`, `subject:`, `is:read`).
 *
 * An active chip shows what it asks for — "From: anna", "In: Sent" — and its cross takes that out
 * of the query. An inactive one says what it will add.
 */
@Composable
internal fun FilterChipRow(
    query: SearchQuery,
    onTap: (QuickFilter) -> Unit,
    onRemove: (QuickFilter) -> Unit,
    onRemoveOperator: (String) -> Unit,
    onDate: (DateRange) -> Unit,
    onFolder: (MailboxRole) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val (on, off) = QuickFilter.entries.partition { it.isActive(query) }

    // Back to the start whenever what is on changes: a chip turned on moves to
    // the front, and the row would otherwise stay scrolled to where the menu
    // was opened, with the new chip out of view.
    LaunchedEffect(on, query.to, query.subject, query.isRead) { scroll.animateScrollTo(0) }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalScroll(scroll)
                .padding(
                    horizontal = PlMailTheme.spacing.gutter,
                    vertical = PlMailTheme.spacing.small,
                ),
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small),
    ) {
        // On first, so what the query asks for is in view on a phone: in a
        // fixed order an active "From: anna" or "In: Sent" sat off the right
        // edge behind three chips that were not on.
        on.forEach { filter ->
            key(filter) { QuickChip(filter, query, true, onTap, onRemove, onDate, onFolder) }
        }

        query.to
            ?.takeIf { it.isNotBlank() }
            ?.let {
                SearchChip(stringResource(R.string.chip_to, it), active = true) {
                    onRemoveOperator("to")
                }
            }
        query.subject
            ?.takeIf { it.isNotBlank() }
            ?.let {
                SearchChip(stringResource(R.string.chip_subject, it), active = true) {
                    onRemoveOperator("subject")
                }
            }
        if (query.isRead) {
            SearchChip(stringResource(R.string.chip_read), active = true) {
                onRemoveOperator("is")
            }
        }

        off.forEach { filter ->
            key(filter) { QuickChip(filter, query, false, onTap, onRemove, onDate, onFolder) }
        }
    }
}

/** One quick filter, with the menu the date and folder chips open. */
@Composable
private fun QuickChip(
    filter: QuickFilter,
    query: SearchQuery,
    active: Boolean,
    onTap: (QuickFilter) -> Unit,
    onRemove: (QuickFilter) -> Unit,
    onDate: (DateRange) -> Unit,
    onFolder: (MailboxRole) -> Unit,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }

    Box {
        SearchChip(
            label = chipLabel(filter, query),
            active = active,
            onClick = {
                when {
                    active -> onRemove(filter)
                    filter.asks -> choosing = true
                    else -> onTap(filter)
                }
            },
        )

        DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
            when (filter) {
                QuickFilter.DATE ->
                    DateRange.entries.forEach { range ->
                        DropdownMenuItem(
                            text = { Text(stringResource(range.label)) },
                            onClick = {
                                choosing = false
                                onDate(range)
                            },
                        )
                    }

                QuickFilter.FOLDER ->
                    FOLDER_CHOICES.forEach { role ->
                        DropdownMenuItem(
                            text = { Text(stringResource(folderLabel(role))) },
                            onClick = {
                                choosing = false
                                onFolder(role)
                            },
                        )
                    }

                else -> Unit
            }
        }
    }
}

@Composable
private fun SearchChip(label: String, active: Boolean, onClick: () -> Unit) {
    val colors = PlMailTheme.colors

    FilterChip(
        selected = active,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon =
            if (active) {
                {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.filter_remove, label),
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                }
            } else null,
        shape = RoundedCornerShape(percent = 50),
        colors =
            FilterChipDefaults.filterChipColors(
                containerColor = colors.surface,
                labelColor = colors.inkSoft,
                selectedContainerColor = colors.accentSoft,
                selectedLabelColor = colors.accent,
                selectedTrailingIconColor = colors.accent,
            ),
        border =
            FilterChipDefaults.filterChipBorder(
                enabled = true,
                selected = active,
                borderColor = colors.lineStrong,
                selectedBorderColor = colors.accent,
                selectedBorderWidth = 1.dp,
            ),
    )
}

@Composable
private fun chipLabel(filter: QuickFilter, query: SearchQuery): String =
    when (filter) {
        QuickFilter.UNREAD -> stringResource(R.string.chip_unread)
        QuickFilter.ATTACHMENT -> stringResource(R.string.chip_attachment)
        QuickFilter.STARRED -> stringResource(R.string.chip_starred)
        QuickFilter.FROM ->
            query.from?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.chip_from, it) }
                ?: stringResource(R.string.filter_from)
        QuickFilter.DATE ->
            query.after?.let { stringResource(R.string.chip_after, it.asDate()) }
                ?: query.before?.let { stringResource(R.string.chip_before, it.asDate()) }
                ?: stringResource(R.string.filter_date)
        QuickFilter.FOLDER ->
            query.mailbox?.let { stringResource(R.string.chip_in, stringResource(folderLabel(it))) }
                ?: stringResource(R.string.filter_folder)
    }

private val DateRange.label: Int
    get() =
        when (this) {
            DateRange.TODAY -> R.string.search_date_today
            DateRange.WEEK -> R.string.search_date_week
            DateRange.MONTH -> R.string.search_date_month
            DateRange.YEAR -> R.string.search_date_year
        }

/** A folder by its role, in the reader's words; Inbox is never the server's own name for it. */
private fun folderLabel(role: MailboxRole): Int =
    when (role) {
        MailboxRole.INBOX -> R.string.search_folder_inbox
        MailboxRole.SENT -> R.string.search_folder_sent
        MailboxRole.DRAFTS -> R.string.search_folder_drafts
        MailboxRole.ARCHIVE -> R.string.search_folder_archive
        MailboxRole.JUNK -> R.string.search_folder_junk
        MailboxRole.TRASH -> R.string.search_folder_trash
        else -> R.string.search_folder_inbox
    }

/**
 * What has to be said above the rows: a contradiction in the query, and accounts that were not
 * searched at all because they lack the folder `in:` named.
 */
@Composable
private fun Notes(state: SearchUiState, skipped: List<String>) {
    val notes = buildList {
        // Both set is contradictory and matches nothing on every client, which
        // is reproduced rather than resolved -- so it has to be *said*, or the
        // reader sees an empty list and no reason for it.
        if (state.parsed.isRead && state.parsed.isUnread) {
            add(stringResource(R.string.search_contradiction) to true)
        }
        skipped.forEach { account ->
            add(
                stringResource(
                    R.string.search_account_lacks_mailbox,
                    account.substringAfterLast('/'),
                ) to false
            )
        }
    }

    notes.forEach { (text, isProblem) ->
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isProblem) PlMailTheme.colors.danger else PlMailTheme.colors.inkMuted,
            modifier =
                Modifier.padding(
                    horizontal = PlMailTheme.spacing.gutter,
                    vertical = PlMailTheme.spacing.tiny,
                ),
        )
    }
}

/**
 * The recent searches, as a list from the top (#205).
 *
 * They used to sit in the middle of the empty page as bordered chips, centred like an apology. A
 * list reads top-down like everything else on the phone, a long query gets the whole width, and
 * each row is one tap target with its own small cross.
 */
@Composable
internal fun RecentSearches(
    recent: List<String>,
    onChoose: (String) -> Unit,
    onForget: (String) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (recent.isEmpty()) return

    LazyColumn(modifier = modifier.fillMaxSize()) {
        item {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(
                            start = PlMailTheme.spacing.gutter,
                            end = PlMailTheme.spacing.small,
                            top = PlMailTheme.spacing.medium,
                        ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeading(stringResource(R.string.search_recent), Modifier.weight(1f))
                TextButton(onClick = onClearAll) {
                    Text(
                        stringResource(R.string.search_clear_recent),
                        color = PlMailTheme.colors.accent,
                    )
                }
            }
        }

        items(count = recent.size, key = { recent[it] }) { index ->
            val query = recent[index]

            SuggestionRow(
                icon = { RowIcon(Icons.Default.History) },
                text = query,
                onClick = { onChoose(query) },
                trailing = {
                    IconButton(onClick = { onForget(query) }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.search_forget, query),
                            tint = PlMailTheme.colors.inkFaint,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
            )
        }
    }
}

/**
 * Ways to finish a query while it is being typed: run it as it stands, search for a person whose
 * address matches the word being typed, or take up an earlier search that contains it.
 */
@Composable
internal fun Suggestions(
    query: String,
    people: List<EmailAddress>,
    recent: List<String>,
    onSearch: () -> Unit,
    onPerson: (String) -> Unit,
    onRecent: (String) -> Unit,
    onEditRecent: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxSize()) {
        item {
            SuggestionRow(
                icon = { RowIcon(Icons.Default.Search, tint = PlMailTheme.colors.accent) },
                text = stringResource(R.string.search_for, query.trim()),
                onClick = onSearch,
            )
        }

        if (people.isNotEmpty()) {
            item {
                SectionHeading(
                    stringResource(R.string.search_people),
                    Modifier.padding(
                        start = PlMailTheme.spacing.gutter,
                        top = PlMailTheme.spacing.medium,
                        bottom = PlMailTheme.spacing.tiny,
                    ),
                )
            }

            items(count = people.size) { index ->
                val person = people[index]
                val email = person.email.orEmpty()

                SuggestionRow(
                    icon = { RowIcon(Icons.Default.Person) },
                    text = person.display,
                    secondary = email.takeIf { it != person.display },
                    onClick = { onPerson(email) },
                )
            }
        }

        if (recent.isNotEmpty()) {
            item {
                SectionHeading(
                    stringResource(R.string.search_recent),
                    Modifier.padding(
                        start = PlMailTheme.spacing.gutter,
                        top = PlMailTheme.spacing.medium,
                        bottom = PlMailTheme.spacing.tiny,
                    ),
                )
            }

            items(count = recent.size) { index ->
                val earlier = recent[index]

                SuggestionRow(
                    icon = { RowIcon(Icons.Default.History) },
                    text = earlier,
                    onClick = { onRecent(earlier) },
                    trailing = {
                        IconButton(onClick = { onEditRecent("$earlier ") }) {
                            Icon(
                                Icons.Default.NorthWest,
                                contentDescription =
                                    stringResource(R.string.search_edit_recent, earlier),
                                tint = PlMailTheme.colors.inkFaint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = PlMailTheme.colors.inkMuted,
        modifier = modifier,
    )
}

@Composable
private fun RowIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: androidx.compose.ui.graphics.Color = PlMailTheme.colors.inkFaint,
) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
}

@Composable
private fun SuggestionRow(
    icon: @Composable () -> Unit,
    text: String,
    onClick: () -> Unit,
    secondary: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 52.dp)
                .clickable(onClick = onClick)
                .padding(
                    start = PlMailTheme.spacing.gutter,
                    end =
                        if (trailing == null) PlMailTheme.spacing.gutter
                        else PlMailTheme.spacing.tiny,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.large),
    ) {
        icon()

        Column(modifier = Modifier.weight(1f).padding(vertical = PlMailTheme.spacing.small)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = PlMailTheme.colors.inkSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (secondary != null) {
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        trailing?.invoke()
    }
}

/** A date as the reader writes one, in their zone. */
private fun Instant.asDate(): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withZone(ZoneId.systemDefault())
        .format(this)
