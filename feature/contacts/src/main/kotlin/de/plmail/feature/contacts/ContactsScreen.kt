package de.plmail.feature.contacts

import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plmail.core.data.MailLocation
import de.plmail.jmap.protocol.ContactId

/**
 * Somebody to open the contacts on, from outside: the sender of a message. Their contact page when
 * one of the user's contacts has [address], and otherwise a new contact with the name and address
 * filled in.
 */
data class ContactOpening(val name: String?, val address: String)

/**
 * Contacts (#117): the list, a contact's page, the editor, and the duplicates the server finds.
 *
 * The module owns its own pages and the back between them, as the calendar does; what :app decides
 * is only whether contacts or mail is on screen. [onWrite] starts a message to an address, which
 * the composer in :app does.
 */
@Composable
fun ContactsScreen(
    /** Null when this is its own app: no arrow, and back from the first page leaves the app. */
    onBack: (() -> Unit)?,
    onWrite: (address: String) -> Unit,
    opening: ContactOpening? = null,
    /** Opens a conversation from a contact's mail; null leaves those rows untappable. */
    onOpenMail: ((MailLocation) -> Unit)? = null,
    viewModel: ContactsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbars = remember { SnackbarHostState() }
    val resources = LocalResources.current
    var stack by
        rememberSaveable(stateSaver = PageStackSaver) {
            mutableStateOf(listOf<ContactsPage>(ContactsPage.List))
        }
    var opened by rememberSaveable { mutableStateOf(false) }

    fun push(page: ContactsPage) {
        stack = stack + page
    }

    fun pop() {
        if (stack.size > 1) stack = stack.dropLast(1) else onBack?.invoke()
    }

    // The sender's page, or a new contact for them — decided once the book is read, which is
    // what says whether they are in it.
    LaunchedEffect(opening, state.book) {
        val book = state.book ?: return@LaunchedEffect
        if (opening == null || opened) return@LaunchedEffect

        opened = true
        val known = book.byAddress(opening.address)
        stack =
            if (known != null) listOf(ContactsPage.Detail(known.id.value))
            else listOf(ContactsPage.Editor(null, opening.name, opening.address))
    }

    // The view model outlives the screen, so the book is read again each time the contacts open:
    // a contact made on the web since is there the next time somebody looks.
    LaunchedEffect(Unit) { viewModel.refresh() }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ContactsEvent.Saved -> {
                    val editor = stack.lastOrNull() as? ContactsPage.Editor
                    if (editor != null) {
                        viewModel.dropDraft(editor.id ?: "new")
                        // A new contact's page replaces its editor, so Back from it goes to the
                        // list rather than into the form again.
                        stack =
                            if (editor.id == null && event.id.value.isNotEmpty()) {
                                stack.dropLast(1) + ContactsPage.Detail(event.id.value)
                            } else {
                                stack.dropLast(1)
                            }
                    }
                    snackbars.showSnackbar(resources.getString(R.string.contacts_saved))
                }
                ContactsEvent.Deleted -> {
                    stack =
                        stack
                            .filterNot { it is ContactsPage.Detail || it is ContactsPage.Editor }
                            .ifEmpty { listOf(ContactsPage.List) }
                    snackbars.showSnackbar(resources.getString(R.string.contacts_deleted))
                }
                is ContactsEvent.Merged -> {
                    val result =
                        snackbars.showSnackbar(
                            message = resources.getString(R.string.contacts_merged),
                            actionLabel = resources.getString(R.string.contacts_undo),
                            duration = SnackbarDuration.Long,
                        )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.undoMerge(event.mergeRecordId)
                    }
                }
                is ContactsEvent.OpenMail -> onOpenMail?.invoke(event.location)
                ContactsEvent.MailGone ->
                    snackbars.showSnackbar(resources.getString(R.string.contacts_mail_gone))
                ContactsEvent.MergeUndone ->
                    snackbars.showSnackbar(resources.getString(R.string.contacts_merge_undone))
                is ContactsEvent.Failed ->
                    snackbars.showSnackbar(
                        event.detail?.let {
                            resources.getString(R.string.contacts_failed_because, it)
                        } ?: resources.getString(R.string.contacts_failed)
                    )
            }
        }
    }

    // The editor asks before it throws away a change, and handles Back itself.
    // Not on the list when this is its own app: back there falls through to the
    // activity, which finishes, as leaving any app does.
    BackHandler(
        enabled = stack.last() !is ContactsPage.Editor && (stack.size > 1 || onBack != null)
    ) {
        pop()
    }

    when (val page = stack.last()) {
        ContactsPage.List ->
            ContactsListScreen(
                state = state,
                snackbars = snackbars,
                onBack = onBack,
                onQuery = viewModel::setQuery,
                onRetry = viewModel::refresh,
                onOpen = { push(ContactsPage.Detail(it.value)) },
                onNew = { push(ContactsPage.Editor(null)) },
                onDuplicates = {
                    viewModel.findDuplicates()
                    push(ContactsPage.Duplicates)
                },
            )
        is ContactsPage.Detail -> {
            val id = ContactId(page.id)
            val card = state.book?.card(id)

            if (card == null) {
                // Gone — merged away or deleted on the web while this page was behind another.
                LaunchedEffect(page) { if (state.book != null) pop() }
            } else {
                ContactDetailScreen(
                    card = card,
                    bookName = state.book?.book(card.addressBookId)?.name,
                    mayWrite = state.book?.mayWrite(card) == true,
                    references = state.references[id],
                    snackbars = snackbars,
                    onBack = ::pop,
                    onEdit = { push(ContactsPage.Editor(page.id)) },
                    onDelete = { viewModel.delete(id) },
                    onWrite = onWrite,
                    onLoadReferences = { viewModel.loadReferences(id) },
                    onOpenMail = onOpenMail?.let { { emailId -> viewModel.openMail(emailId) } },
                )
            }
        }
        is ContactsPage.Editor -> {
            val original = page.id?.let { state.book?.card(ContactId(it)) }

            val editor = page.id ?: "new"

            ContactEditorScreen(
                original = original,
                prefillName = page.name,
                prefillAddress = page.address,
                books = state.book?.writable.orEmpty(),
                needsSyncedBook = page.id == null && state.book?.needsSyncedBook == true,
                isSaving = state.isSaving,
                snackbars = snackbars,
                kept = viewModel.draft(editor),
                onDraft = { viewModel.keepDraft(editor, it) },
                onClose = {
                    viewModel.dropDraft(editor)
                    pop()
                },
                onSave = { draft, book -> viewModel.save(original, draft, book) },
            )
        }
        ContactsPage.Duplicates ->
            DuplicatesScreen(
                state = state,
                snackbars = snackbars,
                onBack = ::pop,
                onMerge = viewModel::merge,
            )
    }
}

/** Where the contacts can be, for their own back stack. Ids as strings, so they can be saved. */
internal sealed interface ContactsPage {
    data object List : ContactsPage

    data class Detail(val id: String) : ContactsPage

    /** [id] null is a new contact, with [name] and [address] filled in when they are given. */
    data class Editor(val id: String?, val name: String? = null, val address: String? = null) :
        ContactsPage

    data object Duplicates : ContactsPage
}

/** The stack as a flat list of strings, four per page, so a rotation keeps the page on screen. */
private val PageStackSaver =
    listSaver<List<ContactsPage>, String>(
        save = { pages ->
            pages.flatMap { page ->
                when (page) {
                    ContactsPage.List -> listOf("list", "", "", "")
                    is ContactsPage.Detail -> listOf("detail", page.id, "", "")
                    is ContactsPage.Editor ->
                        listOf(
                            "editor",
                            page.id.orEmpty(),
                            page.name.orEmpty(),
                            page.address.orEmpty(),
                        )
                    ContactsPage.Duplicates -> listOf("duplicates", "", "", "")
                }
            }
        },
        restore = { flat ->
            flat
                .chunked(4)
                .mapNotNull { (kind, id, name, address) ->
                    when (kind) {
                        "list" -> ContactsPage.List
                        "detail" -> ContactsPage.Detail(id)
                        "editor" ->
                            ContactsPage.Editor(
                                id.ifEmpty { null },
                                name.ifEmpty { null },
                                address.ifEmpty { null },
                            )
                        "duplicates" -> ContactsPage.Duplicates
                        else -> null
                    }
                }
                .ifEmpty { listOf(ContactsPage.List) }
        },
    )
