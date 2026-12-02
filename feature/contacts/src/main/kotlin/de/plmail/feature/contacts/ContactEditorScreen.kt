package de.plmail.feature.contacts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.contacts.AddressBook
import de.plmail.jmap.contacts.CardAddress
import de.plmail.jmap.contacts.CardEmail
import de.plmail.jmap.contacts.CardPhone
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.contacts.ContactDraft
import de.plmail.jmap.contacts.ContactLabel
import de.plmail.jmap.contacts.PhotoChange
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The editor, for a new contact ([original] null) or one that exists.
 *
 * Holds a [ContactDraft], and a save sends only what changed — see there. A new contact goes in the
 * default book unless the user picks another one they may write to. Back with changes asks first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContactEditorScreen(
    original: ContactCard?,
    prefillName: String?,
    prefillAddress: String?,
    books: List<AddressBook>,
    isSaving: Boolean,
    snackbars: SnackbarHostState,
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
    var draft by remember(original?.id) { mutableStateOf(start) }
    var bookId by rememberSaveable { mutableStateOf(books.firstOrNull()?.id) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var askDiscard by remember { mutableStateOf(false) }
    var showErrors by remember { mutableStateOf(false) }

    val changed = draft != start
    val close = { if (changed) askDiscard = true else onClose() }

    BackHandler(onBack = close)

    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                scope.launch {
                    val shrunk = withContext(Dispatchers.IO) { shrink(context, uri) }
                    if (shrunk != null) {
                        preview = shrunk.first
                        draft = draft.copy(photo = PhotoChange.New(shrunk.second, "image/jpeg"))
                    }
                }
            }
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
                            }
                        ) {
                            Text(stringResource(R.string.contacts_save))
                        }
                    }
                },
            )
        },
    ) { insets ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .padding(insets)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = theme.spacing.gutter)
                    .padding(bottom = theme.spacing.xxLarge),
            verticalArrangement = Arrangement.spacedBy(theme.spacing.small),
        ) {
            PhotoRow(
                original = original,
                draft = draft,
                preview = preview,
                onPick = {
                    picker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onRemove = {
                    preview = null
                    draft =
                        draft.copy(
                            photo =
                                if (original == null) PhotoChange.Unchanged else PhotoChange.Removed
                        )
                },
            )

            if (original == null && books.size > 1) {
                BookChoice(books, bookId) { bookId = it }
            }

            if (showErrors && !draft.hasName) {
                Text(
                    stringResource(R.string.contacts_needs_name),
                    color = theme.colors.danger,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Field(R.string.contacts_given_name, draft.givenName, words = true) {
                draft = draft.withName(given = it, surname = draft.surname)
            }
            Field(R.string.contacts_surname, draft.surname, words = true) {
                draft = draft.withName(given = draft.givenName, surname = it)
            }
            Field(R.string.contacts_display_name, draft.displayName, words = true) {
                draft = draft.copy(displayName = it)
            }
            Field(R.string.contacts_nickname, draft.nickname, words = true) {
                draft = draft.copy(nickname = it)
            }
            Field(R.string.contacts_company, draft.company, words = true) {
                draft = draft.copy(company = it)
            }
            Field(R.string.contacts_department, draft.department, words = true) {
                draft = draft.copy(department = it)
            }
            Field(R.string.contacts_job_title, draft.jobTitle, words = true) {
                draft = draft.copy(jobTitle = it)
            }

            Section(R.string.contacts_emails)
            draft.emails.forEachIndexed { index, email ->
                Entry(
                    value = email.address,
                    label = email.label,
                    labels = ENTRY_LABELS,
                    keyboard = KeyboardType.Email,
                    hint = R.string.contacts_email,
                    onValue = {
                        draft =
                            draft.copy(
                                emails = draft.emails.replace(index, email.copy(address = it))
                            )
                    },
                    onLabel = {
                        draft =
                            draft.copy(emails = draft.emails.replace(index, email.copy(label = it)))
                    },
                    onRemove = { draft = draft.copy(emails = draft.emails.without(index)) },
                )
            }
            AddButton(R.string.contacts_add_email) {
                draft = draft.copy(emails = draft.emails + CardEmail(""))
            }

            Section(R.string.contacts_phones)
            draft.phones.forEachIndexed { index, phone ->
                Entry(
                    value = phone.number,
                    label = phone.label,
                    labels = PHONE_LABELS,
                    keyboard = KeyboardType.Phone,
                    hint = R.string.contacts_phone,
                    onValue = {
                        draft =
                            draft.copy(
                                phones = draft.phones.replace(index, phone.copy(number = it))
                            )
                    },
                    onLabel = {
                        draft =
                            draft.copy(phones = draft.phones.replace(index, phone.copy(label = it)))
                    },
                    onRemove = { draft = draft.copy(phones = draft.phones.without(index)) },
                )
            }
            AddButton(R.string.contacts_add_phone) {
                draft = draft.copy(phones = draft.phones + CardPhone("", ContactLabel.MOBILE))
            }

            Section(R.string.contacts_addresses)
            draft.addresses.forEachIndexed { index, address ->
                AddressEntry(
                    address = address,
                    onChange = {
                        draft = draft.copy(addresses = draft.addresses.replace(index, it))
                    },
                    onRemove = { draft = draft.copy(addresses = draft.addresses.without(index)) },
                )
            }
            AddButton(R.string.contacts_add_address) {
                draft = draft.copy(addresses = draft.addresses + CardAddress(ContactLabel.HOME))
            }

            Section(R.string.contacts_more_section)
            Field(
                R.string.contacts_birthday,
                draft.birthday,
                hint = stringResource(R.string.contacts_birthday_hint),
                isError = showErrors && !draft.isBirthdayValid,
            ) {
                draft = draft.copy(birthday = it)
            }
            Field(
                R.string.contacts_tags,
                draft.tags.joinToString(", "),
                hint = stringResource(R.string.contacts_tags_hint),
            ) {
                draft = draft.copy(tags = it.split(',').map(String::trimStart))
            }
            Field(R.string.contacts_notes, draft.notes, singleLine = false, sentences = true) {
                draft = draft.copy(notes = it)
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

/**
 * The draft with a new given name and surname, and the display name following them while it is
 * still the two of them — as it is when nobody has typed one of their own.
 */
internal fun ContactDraft.withName(given: String, surname: String): ContactDraft {
    val was = listOf(givenName, this.surname).filter { it.isNotBlank() }.joinToString(" ")
    val follows = displayName.isBlank() || displayName.trim() == was
    val now = listOf(given, surname).map(String::trim).filter { it.isNotEmpty() }.joinToString(" ")

    return copy(
        givenName = given,
        surname = surname,
        displayName = if (follows) now else displayName,
    )
}

/** A new contact for somebody a message came from: their name split in two, and the address. */
internal fun prefilled(name: String?, address: String?): ContactDraft {
    val words =
        name
            ?.trim()
            ?.takeUnless { "@" in it }
            ?.split(Regex("\\s+"))
            ?.filter { it.isNotEmpty() }
            .orEmpty()
    val draft =
        ContactDraft(
            emails =
                address?.trim()?.takeIf { it.isNotEmpty() }?.let { listOf(CardEmail(it)) }.orEmpty()
        )

    return when (words.size) {
        0 -> draft
        1 -> draft.withName(given = words[0], surname = "")
        else -> draft.withName(given = words.dropLast(1).joinToString(" "), surname = words.last())
    }
}

@Composable
private fun PhotoRow(
    original: ContactCard?,
    draft: ContactDraft,
    preview: Bitmap?,
    onPick: () -> Unit,
    onRemove: () -> Unit,
) {
    val theme = PlMailTheme.values
    // Whether the card has a photo is known once the avatar has loaded one.
    var hasStored by remember(original?.id) { mutableStateOf(false) }
    val hasPhoto = preview != null || (hasStored && draft.photo == PhotoChange.Unchanged)

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = theme.spacing.medium),
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(72.dp)) {
            when {
                preview != null ->
                    Image(
                        bitmap = preview.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(72.dp).clip(CircleShape),
                    )
                original != null && draft.photo == PhotoChange.Unchanged ->
                    ContactAvatar(original, size = 72.dp, onPhoto = { hasStored = true })
                else ->
                    de.plmail.core.designsystem.PlMailAvatar(
                        seed = draft.emails.firstOrNull()?.address ?: draft.displayName,
                        label = draft.displayName.take(1).uppercase().ifEmpty { "?" },
                        modifier = Modifier.size(72.dp),
                    )
            }
        }
        TextButton(onClick = onPick) { Text(stringResource(R.string.contacts_photo_pick)) }
        if (hasPhoto) {
            TextButton(onClick = onRemove) { Text(stringResource(R.string.contacts_photo_remove)) }
        }
    }
}

@Composable
private fun BookChoice(books: List<AddressBook>, chosen: String?, onChoose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = books.firstOrNull { it.id == chosen }?.name ?: books.first().name

    Box {
        OutlinedTextField(
            value = name,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.contacts_save_to)) },
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                TextButton(onClick = { open = true }) {
                    Text(stringResource(R.string.contacts_change))
                }
            },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            books.forEach { book ->
                DropdownMenuItem(
                    text = { Text(book.name) },
                    onClick = {
                        open = false
                        onChoose(book.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun Field(
    label: Int,
    value: String,
    hint: String? = null,
    words: Boolean = false,
    sentences: Boolean = false,
    singleLine: Boolean = true,
    isError: Boolean = false,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        placeholder = hint?.let { { Text(it) } },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        isError = isError,
        keyboardOptions =
            KeyboardOptions(
                capitalization =
                    when {
                        words -> KeyboardCapitalization.Words
                        sentences -> KeyboardCapitalization.Sentences
                        else -> KeyboardCapitalization.None
                    }
            ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Section(title: Int) {
    val theme = PlMailTheme.values

    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = theme.colors.inkSoft,
        modifier = Modifier.padding(top = theme.spacing.medium),
    )
}

@Composable
private fun Entry(
    value: String,
    label: ContactLabel,
    labels: List<ContactLabel>,
    keyboard: KeyboardType,
    hint: Int,
    onValue: (String) -> Unit,
    onLabel: (ContactLabel) -> Unit,
    onRemove: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            label = { Text(stringResource(hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            modifier = Modifier.weight(1f),
        )
        LabelChoice(label, labels, onLabel)
        IconButton(onClick = onRemove) {
            Icon(Icons.Filled.Close, stringResource(R.string.contacts_remove))
        }
    }
}

@Composable
private fun LabelChoice(
    label: ContactLabel,
    labels: List<ContactLabel>,
    onLabel: (ContactLabel) -> Unit,
) {
    var open by remember { mutableStateOf(false) }

    Box {
        TextButton(onClick = { open = true }) { Text(labelName(label)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            labels.forEach {
                DropdownMenuItem(
                    text = { Text(labelName(it)) },
                    onClick = {
                        open = false
                        onLabel(it)
                    },
                )
            }
        }
    }
}

@Composable
private fun AddressEntry(
    address: CardAddress,
    onChange: (CardAddress) -> Unit,
    onRemove: () -> Unit,
) {
    val theme = PlMailTheme.values

    Column(verticalArrangement = Arrangement.spacedBy(theme.spacing.tiny)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LabelChoice(address.label, ENTRY_LABELS) { onChange(address.copy(label = it)) }
            Box(Modifier.weight(1f))
            IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Close, stringResource(R.string.contacts_remove))
            }
        }
        Field(R.string.contacts_street, address.street.orEmpty(), words = true) {
            onChange(address.copy(street = it))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
            Box(Modifier.weight(1f)) {
                Field(R.string.contacts_postcode, address.postcode.orEmpty()) {
                    onChange(address.copy(postcode = it))
                }
            }
            Box(Modifier.weight(2f)) {
                Field(R.string.contacts_city, address.locality.orEmpty(), words = true) {
                    onChange(address.copy(locality = it))
                }
            }
        }
        Field(R.string.contacts_region, address.region.orEmpty(), words = true) {
            onChange(address.copy(region = it))
        }
        Field(R.string.contacts_country, address.country.orEmpty(), words = true) {
            onChange(address.copy(country = it))
        }
    }
}

@Composable
private fun AddButton(text: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(Icons.Filled.Add, contentDescription = null)
        Text(stringResource(text))
    }
}

private fun <T> List<T>.replace(index: Int, item: T): List<T> =
    toMutableList().also { it[index] = item }

private fun <T> List<T>.without(index: Int): List<T> = filterIndexed { i, _ -> i != index }

private val ENTRY_LABELS = listOf(ContactLabel.HOME, ContactLabel.WORK, ContactLabel.OTHER)
private val PHONE_LABELS =
    listOf(ContactLabel.MOBILE, ContactLabel.HOME, ContactLabel.WORK, ContactLabel.OTHER)

/**
 * The picked picture at most [PHOTO_EDGE] pixels on its longer side, as a JPEG: what goes in the
 * card, and a preview. The server keeps a photo as it is given, and a phone camera's twelve
 * megapixels would travel inside every card read after it.
 */
private fun shrink(context: Context, uri: Uri): Pair<Bitmap, ByteArray>? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, bounds)
    }

    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_EDGE) sample *= 2

    val decoded =
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(
                it,
                null,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        } ?: return null
    val scale = PHOTO_EDGE.toFloat() / maxOf(decoded.width, decoded.height)
    val bitmap =
        if (scale < 1f) {
            decoded.scale((decoded.width * scale).toInt(), (decoded.height * scale).toInt())
        } else {
            decoded
        }
    val bytes =
        ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)
            it.toByteArray()
        }

    bitmap to bytes
}
    .getOrNull()

private const val PHOTO_EDGE = 512
