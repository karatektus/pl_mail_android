package de.plmail.feature.contacts

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.plmail.core.designsystem.PlMailAvatar
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.contacts.AddressBook
import de.plmail.jmap.contacts.CardAddress
import de.plmail.jmap.contacts.CardDate
import de.plmail.jmap.contacts.CardEmail
import de.plmail.jmap.contacts.CardIm
import de.plmail.jmap.contacts.CardLink
import de.plmail.jmap.contacts.CardPhone
import de.plmail.jmap.contacts.CardRelation
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.contacts.ContactDraft
import de.plmail.jmap.contacts.ContactLabel
import de.plmail.jmap.contacts.CustomField
import de.plmail.jmap.contacts.DateLabel
import de.plmail.jmap.contacts.PhotoChange
import kotlin.reflect.KProperty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The editor, for a new contact ([original] null) or one that exists — the web's, on a phone.
 *
 * One name field, its parts on request. Email and phone end in a row to type into. Every other kind
 * of detail shows only when the contact has one, and the chips at the bottom bring the rest, so a
 * contact with an address and a number is a short form. Where the window is wide the kinds are
 * named in a column on the left, as on the web.
 *
 * Holds a [ContactDraft], and a save sends only what changed. Back with changes asks first.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ContactEditorScreen(
    original: ContactCard?,
    prefillName: String?,
    prefillAddress: String?,
    books: List<AddressBook>,
    /** Whether a new contact has no book to go in, which the form then says (#267). */
    needsSyncedBook: Boolean,
    isSaving: Boolean,
    snackbars: SnackbarHostState,
    /** What was typed before the screen was built again, a rotation ago. */
    kept: ContactDraft?,
    onDraft: (ContactDraft) -> Unit,
    onClose: () -> Unit,
    onSave: (ContactDraft, String?) -> Unit,
) {
    val theme = PlMailTheme.values
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val start =
        remember(original?.id) {
            original?.let(ContactDraft::of) ?: prefilled(prefillName, prefillAddress)
        }
    val holder: Kept<ContactDraft> =
        remember(original?.id) { Kept(mutableStateOf(kept ?: start), onDraft) }
    var draft: ContactDraft by holder
    var chosenBook by rememberSaveable { mutableStateOf<String?>(null) }
    // The default until one is chosen: opened from a mail, the form is there before the books.
    val bookId = chosenBook ?: books.firstOrNull()?.id
    var hasStoredPhoto by remember(original?.id) { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    var showErrors by remember { mutableStateOf(false) }
    var showParts by rememberSaveable { mutableStateOf(false) }
    var added by rememberSaveable { mutableStateOf(listOf<String>()) }

    // From the draft, so the picked photo is still there after a rotation.
    val picked = (draft.photo as? PhotoChange.New)?.bytes
    val preview = remember(picked) { picked?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }

    val shown = Section.entries.filter { it.name in added || it.has(start) }
    val close = { if (draft != start) askDiscard = true else onClose() }

    BackHandler(onBack = close)

    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                scope.launch {
                    val shrunk = withContext(Dispatchers.IO) { shrink(context, uri) }
                    if (shrunk != null) {
                        draft = draft.copy(photo = PhotoChange.New(shrunk.second, "image/jpeg"))
                    }
                }
            }
        }

    fun add(section: Section) {
        added = added + section.name
        draft = section.start(draft)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = theme.colors.surface,
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                colors = barColors(),
                title = {
                    Text(
                        stringResource(
                            if (original == null) R.string.contacts_new else R.string.contacts_edit
                        )
                    )
                },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(Icons.Filled.Close, stringResource(R.string.contacts_cancel))
                    }
                },
                actions = {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.padding(end = theme.spacing.large).size(24.dp)
                        )
                    } else {
                        TextButton(
                            onClick = {
                                if (!draft.hasName || !draft.isBirthdayValid) showErrors = true
                                else onSave(draft, if (original == null) bookId else null)
                            },
                            enabled = !needsSyncedBook,
                        ) {
                            Text(stringResource(R.string.contacts_save))
                        }
                    }
                },
            )
        },
    ) { insets ->
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().padding(insets),
            contentAlignment = Alignment.TopCenter,
        ) {
            val wide = maxWidth >= WIDE

            Column(
                modifier =
                    Modifier.widthIn(max = MAX_FORM_WIDTH)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = theme.spacing.gutter)
                        .padding(bottom = theme.spacing.xxLarge),
                verticalArrangement = Arrangement.spacedBy(theme.spacing.small),
            ) {
                if (needsSyncedBook) {
                    Text(
                        text = stringResource(R.string.contacts_needs_synced_book),
                        style = MaterialTheme.typography.bodyMedium,
                        color = theme.colors.danger,
                        modifier = Modifier.padding(top = theme.spacing.small),
                    )
                }

                NameHeader(
                    original = original,
                    draft = draft,
                    preview = preview,
                    hasStoredPhoto = hasStoredPhoto,
                    showParts = showParts,
                    showErrors = showErrors,
                    wide = wide,
                    onDraft = { draft = it },
                    onToggleParts = { showParts = !showParts },
                    onPick = {
                        picker.launch(
                            PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.ImageOnly
                            )
                        )
                    },
                    onRemovePhoto = {
                        draft =
                            draft.copy(
                                photo =
                                    if (original == null) PhotoChange.Unchanged
                                    else PhotoChange.Removed
                            )
                    },
                    onStoredPhoto = { hasStoredPhoto = true },
                )

                if (original == null && books.size > 1) {
                    BookChoice(books, bookId) { chosenBook = it }
                }

                EditorRow(stringResource(R.string.contacts_emails), wide) {
                    GrowingRows(
                        items = draft.emails,
                        blank = CardEmail(""),
                        onChange = { draft = draft.copy(emails = it) },
                    ) { email, isBlank, change, remove ->
                        EntryRow(
                            value = email.address,
                            onValue = { change(email.copy(address = it)) },
                            placeholder =
                                stringResource(
                                    if (isBlank) R.string.contacts_add_email
                                    else R.string.contacts_email
                                ),
                            keyboard = KeyboardType.Email,
                            label = email.label,
                            labels = ENTRY_LABELS,
                            onLabel = { change(email.copy(label = it)) },
                            showLabel = !isBlank,
                            onRemove = remove,
                        )
                    }
                }

                EditorRow(stringResource(R.string.contacts_phones), wide) {
                    GrowingRows(
                        items = draft.phones,
                        blank = CardPhone("", ContactLabel.MOBILE),
                        onChange = { draft = draft.copy(phones = it) },
                    ) { phone, isBlank, change, remove ->
                        EntryRow(
                            value = phone.number,
                            onValue = { change(phone.copy(number = it)) },
                            placeholder =
                                stringResource(
                                    if (isBlank) R.string.contacts_add_phone
                                    else R.string.contacts_phone
                                ),
                            keyboard = KeyboardType.Phone,
                            label = phone.label,
                            labels = PHONE_LABELS,
                            onLabel = { change(phone.copy(label = it)) },
                            showLabel = !isBlank,
                            onRemove = remove,
                        )
                    }
                }

                shown.forEach { section ->
                    EditorRow(stringResource(section.title), wide) {
                        SectionFields(section, draft, showErrors) { draft = it }
                    }
                }

                val chips = Section.entries.filterNot { it in shown }
                if (chips.isNotEmpty()) {
                    Text(
                        stringResource(R.string.contacts_add_more),
                        style = MaterialTheme.typography.labelLarge,
                        color = theme.colors.inkMuted,
                        modifier = Modifier.padding(top = theme.spacing.medium),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
                        chips.forEach { section ->
                            AssistChip(
                                onClick = { add(section) },
                                label = { Text(stringResource(section.title)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text(stringResource(R.string.contacts_discard_title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        askDiscard = false
                        onClose()
                    }
                ) {
                    Text(stringResource(R.string.contacts_discard))
                }
            },
            dismissButton = {
                TextButton(onClick = { askDiscard = false }) {
                    Text(stringResource(R.string.contacts_keep_editing))
                }
            },
        )
    }
}

/** A draft that hands every change to [keep] as well, so it outlives the screen. */
private class Kept<T>(private val state: MutableState<T>, private val keep: (T) -> Unit) {
    operator fun getValue(owner: Any?, property: KProperty<*>): T = state.value

    operator fun setValue(owner: Any?, property: KProperty<*>, value: T) {
        state.value = value
        keep(value)
    }
}

/**
 * The kinds of detail that show only when filled in or asked for, in the web's order — which is
 * also the order of the chips.
 */
internal enum class Section(val title: Int) {
    WORK(R.string.contacts_section_work),
    DATES(R.string.contacts_section_dates),
    ADDRESSES(R.string.contacts_section_address),
    LINKS(R.string.contacts_section_links),
    PEOPLE(R.string.contacts_section_people),
    IMS(R.string.contacts_section_ims),
    NICKNAME(R.string.contacts_nickname),
    NOTES(R.string.contacts_notes),
    TAGS(R.string.contacts_tags),
    CUSTOM(R.string.contacts_section_custom);

    /** Whether [draft] has something in this section, which shows it from the start. */
    fun has(draft: ContactDraft): Boolean =
        when (this) {
            WORK ->
                listOf(
                        draft.company,
                        draft.jobTitle,
                        draft.department,
                        draft.officeLocation,
                        draft.phoneticCompany,
                    )
                    .any { it.isNotBlank() }
            DATES -> draft.birthday.isNotBlank() || draft.dates.isNotEmpty()
            ADDRESSES -> draft.addresses.isNotEmpty()
            LINKS -> draft.links.isNotEmpty()
            PEOPLE -> draft.related.isNotEmpty()
            IMS -> draft.ims.isNotEmpty()
            NICKNAME -> draft.nickname.isNotBlank()
            NOTES -> draft.notes.isNotBlank()
            TAGS -> draft.tags.isNotEmpty()
            CUSTOM -> draft.customFields.isNotEmpty()
        }

    /** [draft] with a first, empty row of this section to type into, for a list. */
    fun start(draft: ContactDraft): ContactDraft =
        when (this) {
            ADDRESSES ->
                if (draft.addresses.isEmpty())
                    draft.copy(addresses = listOf(CardAddress(ContactLabel.HOME)))
                else draft
            LINKS -> if (draft.links.isEmpty()) draft.copy(links = listOf(CardLink(""))) else draft
            PEOPLE ->
                if (draft.related.isEmpty()) draft.copy(related = listOf(CardRelation("")))
                else draft
            IMS -> if (draft.ims.isEmpty()) draft.copy(ims = listOf(CardIm(user = ""))) else draft
            CUSTOM ->
                if (draft.customFields.isEmpty())
                    draft.copy(customFields = listOf(CustomField("", "")))
                else draft
            else -> draft
        }
}

@Composable
private fun SectionFields(
    section: Section,
    draft: ContactDraft,
    showErrors: Boolean,
    onDraft: (ContactDraft) -> Unit,
) {
    val words = KeyboardCapitalization.Words

    when (section) {
        Section.WORK -> {
            Pair(
                { m ->
                    Field(
                        draft.company,
                        { onDraft(draft.copy(company = it)) },
                        stringResource(R.string.contacts_company),
                        m,
                        capitalization = words,
                    )
                },
                { m ->
                    Field(
                        draft.jobTitle,
                        { onDraft(draft.copy(jobTitle = it)) },
                        stringResource(R.string.contacts_job_title),
                        m,
                        capitalization = words,
                    )
                },
            )
            Pair(
                { m ->
                    Field(
                        draft.department,
                        { onDraft(draft.copy(department = it)) },
                        stringResource(R.string.contacts_department),
                        m,
                        capitalization = words,
                    )
                },
                { m ->
                    Field(
                        draft.officeLocation,
                        { onDraft(draft.copy(officeLocation = it)) },
                        stringResource(R.string.contacts_office),
                        m,
                        capitalization = words,
                    )
                },
            )
            Field(
                draft.phoneticCompany,
                { onDraft(draft.copy(phoneticCompany = it)) },
                stringResource(R.string.contacts_phonetic_company),
            )
        }
        Section.DATES -> {
            Text(
                stringResource(R.string.contacts_birthday),
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
            )
            DateFields(
                value = draft.birthday,
                onChange = { onDraft(draft.copy(birthday = it)) },
                isError = showErrors && !draft.isBirthdayValid && draft.birthday.isNotBlank(),
            )
            AddedRows(draft.dates, { onDraft(draft.copy(dates = it)) }) { date, change, remove ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChoiceButton(date.label, DateLabel.entries, { dateLabelName(it) }) {
                        change(date.copy(label = it))
                    }
                    DateFields(
                        date.date,
                        { change(date.copy(date = it)) },
                        isError = showErrors && !draft.isBirthdayValid,
                        modifier = Modifier.weight(1f),
                    )
                    RemoveButton(remove)
                }
            }
            AddAnother(R.string.contacts_add_date) {
                onDraft(draft.copy(dates = draft.dates + CardDate("", DateLabel.ANNIVERSARY)))
            }
        }
        Section.ADDRESSES -> {
            AddedRows(draft.addresses, { onDraft(draft.copy(addresses = it)) }) {
                address,
                change,
                remove ->
                AddressFields(address, change, remove)
            }
            AddAnother(R.string.contacts_add_address) {
                onDraft(draft.copy(addresses = draft.addresses + CardAddress(ContactLabel.HOME)))
            }
        }
        Section.LINKS -> {
            AddedRows(draft.links, { onDraft(draft.copy(links = it)) }) { link, change, remove ->
                EntryRow(
                    value = link.url,
                    onValue = { change(link.copy(url = it)) },
                    placeholder = stringResource(R.string.contacts_link),
                    keyboard = KeyboardType.Uri,
                    label = link.label,
                    labels = ENTRY_LABELS,
                    onLabel = { change(link.copy(label = it)) },
                    onRemove = remove,
                )
            }
            AddAnother(R.string.contacts_add_link) {
                onDraft(draft.copy(links = draft.links + CardLink("")))
            }
        }
        Section.PEOPLE -> {
            AddedRows(draft.related, { onDraft(draft.copy(related = it)) }) { person, change, remove
                ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(
                        person.name,
                        { change(person.copy(name = it)) },
                        stringResource(R.string.contacts_person_name),
                        capitalization = words,
                        modifier = Modifier.weight(1f),
                    )
                    ChoiceButton(person.relation, CardRelation.RELATIONS, { relationName(it) }) {
                        change(person.copy(relation = it))
                    }
                    RemoveButton(remove)
                }
            }
            AddAnother(R.string.contacts_add_person) {
                onDraft(draft.copy(related = draft.related + CardRelation("")))
            }
        }
        Section.IMS -> {
            AddedRows(draft.ims, { onDraft(draft.copy(ims = it)) }) { im, change, remove ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChoiceButton(im.service, CardIm.SERVICES, { serviceName(it) }) {
                        change(im.copy(service = it))
                    }
                    Field(
                        im.user,
                        { change(im.copy(user = it)) },
                        stringResource(R.string.contacts_im_user),
                        modifier = Modifier.weight(1f),
                    )
                    RemoveButton(remove)
                }
            }
            AddAnother(R.string.contacts_add_im) {
                onDraft(draft.copy(ims = draft.ims + CardIm(user = "")))
            }
        }
        Section.NICKNAME ->
            Field(
                draft.nickname,
                { onDraft(draft.copy(nickname = it)) },
                stringResource(R.string.contacts_nickname),
                capitalization = words,
            )
        Section.NOTES ->
            Field(
                draft.notes,
                { onDraft(draft.copy(notes = it)) },
                stringResource(R.string.contacts_notes),
                capitalization = KeyboardCapitalization.Sentences,
                singleLine = false,
            )
        Section.TAGS ->
            Field(
                draft.tags.joinToString(", "),
                { onDraft(draft.copy(tags = it.split(',').map(String::trimStart))) },
                stringResource(R.string.contacts_tags_hint),
            )
        Section.CUSTOM -> {
            AddedRows(draft.customFields, { onDraft(draft.copy(customFields = it)) }) {
                field,
                change,
                remove ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small),
                ) {
                    Field(
                        field.label,
                        { change(field.copy(label = it)) },
                        stringResource(R.string.contacts_custom_label),
                        capitalization = KeyboardCapitalization.Sentences,
                        modifier = Modifier.weight(1f),
                    )
                    Field(
                        field.value,
                        { change(field.copy(value = it)) },
                        stringResource(R.string.contacts_custom_value),
                        modifier = Modifier.weight(1.4f),
                    )
                    RemoveButton(remove)
                }
            }
            AddAnother(R.string.contacts_add_custom) {
                onDraft(draft.copy(customFields = draft.customFields + CustomField("", "")))
            }
        }
    }
}

/** The photo, the one name field, and its parts on request. */
@Composable
private fun NameHeader(
    original: ContactCard?,
    draft: ContactDraft,
    preview: Bitmap?,
    hasStoredPhoto: Boolean,
    showParts: Boolean,
    showErrors: Boolean,
    wide: Boolean,
    onDraft: (ContactDraft) -> Unit,
    onToggleParts: () -> Unit,
    onPick: () -> Unit,
    onRemovePhoto: () -> Unit,
    onStoredPhoto: () -> Unit,
) {
    val theme = PlMailTheme.values
    val hasPhoto = preview != null || (hasStoredPhoto && draft.photo == PhotoChange.Unchanged)

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = theme.spacing.medium),
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.large),
        verticalAlignment = Alignment.Top,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val avatar = Modifier.size(AVATAR).clip(CircleShape).clickable(onClick = onPick)
            when {
                preview != null ->
                    Image(
                        bitmap = preview.asImageBitmap(),
                        contentDescription = stringResource(R.string.contacts_photo_pick),
                        contentScale = ContentScale.Crop,
                        modifier = avatar,
                    )
                original != null && draft.photo == PhotoChange.Unchanged ->
                    ContactAvatar(
                        original,
                        modifier = avatar,
                        size = AVATAR,
                        onPhoto = onStoredPhoto,
                    )
                else ->
                    PlMailAvatar(
                        seed = draft.emails.firstOrNull()?.address ?: draft.displayName,
                        label = draft.displayName.take(1).uppercase().ifEmpty { "?" },
                        modifier = avatar,
                    )
            }
            TextButton(onClick = if (hasPhoto) onRemovePhoto else onPick) {
                Text(
                    stringResource(
                        if (hasPhoto) R.string.contacts_photo_remove
                        else R.string.contacts_photo_pick
                    ),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            BasicTextField(
                value = draft.displayName,
                onValueChange = { onDraft(draft.withDisplayName(it)) },
                textStyle =
                    MaterialTheme.typography.headlineSmall.copy(
                        color = theme.colors.ink,
                        fontWeight = FontWeight.SemiBold,
                    ),
                cursorBrush = SolidColor(theme.colors.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth().padding(vertical = theme.spacing.small),
                decorationBox = { field ->
                    if (draft.displayName.isEmpty()) {
                        Text(
                            stringResource(R.string.contacts_name),
                            style = MaterialTheme.typography.headlineSmall,
                            color =
                                if (showErrors && !draft.hasName) theme.colors.danger
                                else theme.colors.inkFaint,
                        )
                    }
                    field()
                },
            )
            val parts =
                listOf(
                        draft.namePrefix,
                        draft.givenName,
                        draft.middleName,
                        draft.surname,
                        draft.nameSuffix,
                    )
                    .filter { it.isNotBlank() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (parts.isNotEmpty() && !showParts) {
                    Text(
                        parts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = theme.colors.inkMuted,
                        maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                TextButton(onClick = onToggleParts) {
                    Text(
                        stringResource(
                            if (showParts) R.string.contacts_name_parts_hide
                            else R.string.contacts_name_parts
                        )
                    )
                }
            }
            if (showErrors && !draft.hasName) {
                Text(
                    stringResource(R.string.contacts_needs_name),
                    color = theme.colors.danger,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    if (showParts) NameParts(draft, wide, onDraft)
}

/** Prefix, first, middle and last name, suffix, and how the three names are said. */
@Composable
private fun NameParts(draft: ContactDraft, wide: Boolean, onDraft: (ContactDraft) -> Unit) {
    val theme = PlMailTheme.values
    val words = KeyboardCapitalization.Words
    val fields: List<@Composable (Modifier) -> Unit> =
        listOf(
            { m ->
                Field(
                    draft.namePrefix,
                    { onDraft(draft.copy(namePrefix = it)) },
                    stringResource(R.string.contacts_prefix),
                    m,
                    capitalization = words,
                )
            },
            { m ->
                Field(
                    draft.givenName,
                    { onDraft(draft.withName(it, draft.surname)) },
                    stringResource(R.string.contacts_given_name),
                    m,
                    capitalization = words,
                )
            },
            { m ->
                Field(
                    draft.middleName,
                    { onDraft(draft.copy(middleName = it)) },
                    stringResource(R.string.contacts_middle_name),
                    m,
                    capitalization = words,
                )
            },
            { m ->
                Field(
                    draft.surname,
                    { onDraft(draft.withName(draft.givenName, it)) },
                    stringResource(R.string.contacts_surname),
                    m,
                    capitalization = words,
                )
            },
            { m ->
                Field(
                    draft.nameSuffix,
                    { onDraft(draft.copy(nameSuffix = it)) },
                    stringResource(R.string.contacts_suffix),
                    m,
                )
            },
            { m ->
                Field(
                    draft.phoneticGivenName,
                    { onDraft(draft.copy(phoneticGivenName = it)) },
                    stringResource(R.string.contacts_phonetic_given),
                    m,
                )
            },
            { m ->
                Field(
                    draft.phoneticMiddleName,
                    { onDraft(draft.copy(phoneticMiddleName = it)) },
                    stringResource(R.string.contacts_phonetic_middle),
                    m,
                )
            },
            { m ->
                Field(
                    draft.phoneticSurname,
                    { onDraft(draft.copy(phoneticSurname = it)) },
                    stringResource(R.string.contacts_phonetic_surname),
                    m,
                )
            },
        )

    // Two to a line on a phone too, every part being a word or two; three where it is wide.
    val perLine = if (wide) 3 else 2

    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = theme.spacing.small),
        verticalArrangement = Arrangement.spacedBy(theme.spacing.small),
    ) {
        fields.chunked(perLine).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
                line.forEach { field -> field(Modifier.weight(1f)) }
                repeat(perLine - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Two short fields side by side. */
@Composable
private fun Pair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(PlMailTheme.values.spacing.small)) {
        first(Modifier.weight(1f))
        second(Modifier.weight(1f))
    }
}

/** An email, a number or a website: the value, what it is, and a way to remove it. */
@Composable
private fun EntryRow(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    keyboard: KeyboardType,
    label: ContactLabel,
    labels: List<ContactLabel>,
    onLabel: (ContactLabel) -> Unit,
    onRemove: (() -> Unit)?,
    showLabel: Boolean = true,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Field(value, onValue, placeholder, keyboard = keyboard, modifier = Modifier.weight(1f))
        if (showLabel) ChoiceButton(label, labels, { labelName(it) }, onLabel)
        if (onRemove != null) RemoveButton(onRemove)
    }
}

@Composable
private fun AddressFields(
    address: CardAddress,
    onChange: (CardAddress) -> Unit,
    onRemove: () -> Unit,
) {
    val theme = PlMailTheme.values
    val words = KeyboardCapitalization.Words

    Column(verticalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(
                address.street.orEmpty(),
                { onChange(address.copy(street = it)) },
                stringResource(R.string.contacts_street),
                capitalization = words,
                modifier = Modifier.weight(1f),
            )
            ChoiceButton(address.label, ENTRY_LABELS, { labelName(it) }) {
                onChange(address.copy(label = it))
            }
            RemoveButton(onRemove)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
            Field(
                address.postcode.orEmpty(),
                { onChange(address.copy(postcode = it)) },
                stringResource(R.string.contacts_postcode),
                modifier = Modifier.weight(1f),
            )
            Field(
                address.locality.orEmpty(),
                { onChange(address.copy(locality = it)) },
                stringResource(R.string.contacts_city),
                capitalization = words,
                modifier = Modifier.weight(2f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
            Field(
                address.region.orEmpty(),
                { onChange(address.copy(region = it)) },
                stringResource(R.string.contacts_region),
                capitalization = words,
                modifier = Modifier.weight(1f),
            )
            Field(
                address.country.orEmpty(),
                { onChange(address.copy(country = it)) },
                stringResource(R.string.contacts_country),
                capitalization = words,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun AddAnother(text: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(text))
    }
}

/** Where a new contact goes: the books as segments up to four, as on the web, a menu past that. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookChoice(books: List<AddressBook>, chosen: String?, onChoose: (String) -> Unit) {
    val current = chosen ?: books.first().id

    EditorRow(stringResource(R.string.contacts_save_to), wide = false) {
        if (books.size <= MAX_SEGMENTS) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                books.forEachIndexed { index, book ->
                    SegmentedButton(
                        selected = book.id == current,
                        onClick = { onChoose(book.id) },
                        shape = SegmentedButtonDefaults.itemShape(index, books.size),
                    ) {
                        Text(book.name, maxLines = 1)
                    }
                }
            }
        } else {
            ChoiceButton(books.first { it.id == current }, books, { it.name }) { onChoose(it.id) }
        }
    }
}

private val ENTRY_LABELS = listOf(ContactLabel.HOME, ContactLabel.WORK, ContactLabel.OTHER)
private val PHONE_LABELS =
    listOf(ContactLabel.MOBILE, ContactLabel.HOME, ContactLabel.WORK, ContactLabel.OTHER)

private val AVATAR = 72.dp
private val WIDE = 600.dp
private val MAX_FORM_WIDTH = 760.dp
private const val MAX_SEGMENTS = 4
