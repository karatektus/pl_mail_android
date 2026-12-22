package de.plmail.feature.contacts

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import de.plmail.core.designsystem.PlMailDivider
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.methods.ReferenceEmail
import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * One contact's page: what the card says, which book it is in, and the mail exchanged with them.
 *
 * An address writes to them, a number dials, a postal address opens in a map. Edit and delete are
 * offered only where the book takes writes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContactDetailScreen(
    card: ContactCard,
    bookName: String?,
    mayWrite: Boolean,
    references: List<ReferenceEmail>?,
    snackbars: SnackbarHostState,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onWrite: (String) -> Unit,
    onLoadReferences: () -> Unit,
    /** Opens one of the contact's emails; null when this host cannot show mail. */
    onOpenMail: ((emailId: String) -> Unit)? = null,
) {
    val theme = PlMailTheme.values
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(card.id, card.updated) { onLoadReferences() }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = theme.colors.surface,
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                colors = barColors(),
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.contacts_back),
                        )
                    }
                },
                actions = {
                    if (mayWrite) {
                        IconButton(onClick = onEdit) {
                            Icon(Icons.Outlined.Edit, stringResource(R.string.contacts_edit))
                        }
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, stringResource(R.string.contacts_more))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.contacts_delete)) },
                                onClick = {
                                    menu = false
                                    confirmDelete = true
                                },
                            )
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
                    .padding(bottom = theme.spacing.xxLarge)
        ) {
            Header(card)

            val primary = card.emails.firstOrNull()?.address
            if (primary != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(theme.spacing.small),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    TextButton(onClick = { onWrite(primary) }) {
                        Icon(Icons.Outlined.Email, contentDescription = null)
                        Spacer(Modifier.size(theme.spacing.small))
                        Text(stringResource(R.string.contacts_write))
                    }
                }
            }

            PlMailDivider()

            card.emails.forEach { email ->
                Line(
                    icon = Icons.Outlined.Email,
                    text = email.address,
                    caption = labelName(email.label),
                    onClick = { onWrite(email.address) },
                )
            }
            card.phones.forEach { phone ->
                Line(
                    icon = Icons.Outlined.Call,
                    text = phone.number,
                    caption = labelName(phone.label),
                    onClick = {
                        context.open(Uri.fromParts("tel", phone.number, null), Intent.ACTION_DIAL)
                    },
                )
            }
            card.addresses.forEach { address ->
                val line = address.oneLine()
                Line(
                    icon = Icons.Outlined.Place,
                    text = line,
                    caption = labelName(address.label),
                    onClick = { context.open(("geo:0,0?q=" + Uri.encode(line)).toUri()) },
                )
            }
            card.birthday?.let {
                Line(
                    Icons.Outlined.Cake,
                    readableDate(it),
                    stringResource(R.string.contacts_birthday),
                )
            }
            card.otherDates.forEach { date ->
                Line(Icons.Outlined.Event, readableDate(date.date), dateLabelName(date.label))
            }
            card.links.forEach { link ->
                Line(
                    icon = Icons.Outlined.Link,
                    text = link.url,
                    caption = labelName(link.label),
                    onClick = { context.open(link.url.toUri()) },
                )
            }
            card.onlineServices.forEach { im ->
                Line(Icons.AutoMirrored.Outlined.Chat, im.user, serviceName(im.service))
            }
            card.related.forEach { person ->
                Line(Icons.Outlined.People, person.name, relationName(person.relation))
            }
            card.customFields.forEach { field ->
                Line(Icons.Outlined.Info, field.value, field.label.ifBlank { null })
            }
            if (card.keywords.isNotEmpty()) {
                Line(
                    Icons.Outlined.Sell,
                    card.keywords.joinToString(", "),
                    stringResource(R.string.contacts_tags),
                )
            }
            card.notes?.let {
                Line(
                    Icons.AutoMirrored.Outlined.Notes,
                    it,
                    stringResource(R.string.contacts_notes),
                    maxLines = Int.MAX_VALUE,
                )
            }

            bookName?.let {
                Line(
                    icon = if (mayWrite) Icons.Outlined.People else Icons.Outlined.Lock,
                    text = it,
                    caption =
                        if (mayWrite) stringResource(R.string.contacts_book)
                        else stringResource(R.string.contacts_book_read_only),
                )
            }

            References(references, onOpenMail)
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.contacts_delete_title, card.displayName)) },
            text = { Text(stringResource(R.string.contacts_delete_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    }
                ) {
                    Text(stringResource(R.string.contacts_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.contacts_cancel))
                }
            },
        )
    }
}

@Composable
private fun Header(card: ContactCard) {
    val theme = PlMailTheme.values
    val role =
        listOfNotNull(card.jobTitle, card.department, card.company, card.officeLocation)
            .joinToString(" · ")

    Column(
        modifier = Modifier.fillMaxWidth().padding(theme.spacing.large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(theme.spacing.small),
    ) {
        ContactAvatar(card, size = 96.dp)
        Text(
            text = card.displayName.ifEmpty { stringResource(R.string.contacts_unnamed) },
            style = MaterialTheme.typography.headlineSmall,
            color = theme.colors.ink,
            textAlign = TextAlign.Center,
        )
        card.nickname?.let {
            Text(
                "“$it”",
                style = MaterialTheme.typography.bodyMedium,
                color = theme.colors.inkMuted,
            )
        }
        if (role.isNotEmpty()) {
            Text(
                role,
                style = MaterialTheme.typography.bodyMedium,
                color = theme.colors.inkMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun Line(
    icon: ImageVector,
    text: String,
    caption: String? = null,
    onClick: (() -> Unit)? = null,
    maxLines: Int = 3,
) {
    val theme = PlMailTheme.values

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .let { if (onClick != null) it.clickable(onClick = onClick) else it }
                .heightIn(min = theme.spacing.touchTarget)
                .padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.small),
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.large),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = theme.colors.inkSoft)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                color = theme.colors.ink,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            caption?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = theme.colors.inkMuted)
            }
        }
    }
}

/** The mail exchanged with them, newest first, as the web's contact page lists it. */
@Composable
private fun References(references: List<ReferenceEmail>?, onOpen: ((String) -> Unit)?) {
    val theme = PlMailTheme.values
    val openLabel = stringResource(R.string.contacts_mail_open)

    PlMailDivider()
    Text(
        stringResource(R.string.contacts_mail_with),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = theme.colors.inkSoft,
        modifier =
            Modifier.padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.medium),
    )

    when {
        references == null -> Unit
        references.isEmpty() ->
            Text(
                stringResource(R.string.contacts_mail_none),
                style = MaterialTheme.typography.bodyMedium,
                color = theme.colors.inkMuted,
                modifier = Modifier.padding(horizontal = theme.spacing.gutter),
            )
        else ->
            references.forEach { mail ->
                Column(
                    modifier =
                        Modifier.fillMaxWidth()
                            .let {
                                if (onOpen == null) it
                                else it.clickable(onClickLabel = openLabel) { onOpen(mail.id) }
                            }
                            .padding(
                                horizontal = theme.spacing.gutter,
                                vertical = theme.spacing.small,
                            )
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
                        Text(
                            mail.from?.name?.takeIf { it.isNotBlank() }
                                ?: mail.from?.email.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = theme.colors.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        mail.date?.let {
                            Text(
                                readableInstant(it),
                                style = MaterialTheme.typography.bodySmall,
                                color = theme.colors.inkMuted,
                            )
                        }
                    }
                    Text(
                        mail.subject?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.contacts_no_subject),
                        style = MaterialTheme.typography.bodyMedium,
                        color = theme.colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
    }
}

/** `YYYY-MM-DD` as the phone writes a date, `--MM-DD` as a day and month. */
private fun readableDate(date: String): String = runCatching {
    if (date.startsWith("--")) {
        val pattern = if (Locale.getDefault().language == "ko") "M월 d일" else "d MMMM"
        MonthDay.parse(date).atYear(2000).format(DateTimeFormatter.ofPattern(pattern))
    } else {
        LocalDate.parse(date).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
    }
}
    .getOrDefault(date)

private fun readableInstant(utc: String): String = runCatching {
    Instant.parse(utc)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
}
    .getOrDefault(utc)

private fun Context.open(uri: Uri, action: String = Intent.ACTION_VIEW) {
    try {
        startActivity(Intent(action, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // Nothing on the phone handles it; the text is still there to copy.
    }
}
