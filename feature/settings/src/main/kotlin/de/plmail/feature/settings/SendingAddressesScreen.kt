package de.plmail.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohamedrejeb.richeditor.model.RichTextState
import com.mohamedrejeb.richeditor.model.rememberRichTextState
import com.mohamedrejeb.richeditor.ui.material3.OutlinedRichTextEditor
import de.plmail.core.data.SendingAddress
import de.plmail.core.designsystem.PaneTone
import de.plmail.core.designsystem.PlMailDivider
import de.plmail.core.designsystem.PlMailTheme

/** Which page of the screen is open. */
private sealed interface AddressPage {
    data object List : AddressPage

    data class Edit(val identityId: String) : AddressPage

    data object Add : AddressPage
}

/**
 * One account's sending addresses, their names and signatures (#119), as the web's settings show
 * them, and saved where the web reads them: a signature changed here is the one the browser signs
 * with.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendingAddressesScreen(
    accountKey: String,
    accountName: String,
    onBack: () -> Unit,
    viewModel: SendingAddressesViewModel = hiltViewModel(),
) {
    LaunchedEffect(accountKey) { viewModel.open(accountKey) }

    val addresses by viewModel.list.collectAsStateWithLifecycle()
    val write by viewModel.write.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf<AddressPage>(AddressPage.List) }
    val snackbars = remember { SnackbarHostState() }

    val close = {
        if (page == AddressPage.List) onBack() else page = AddressPage.List
    }
    BackHandler(onBack = close)

    val refused = stringResource(R.string.addresses_refused)
    LaunchedEffect(write) {
        when (val now = write) {
            AddressWrite.Done -> {
                page = AddressPage.List
                viewModel.settle()
            }
            is AddressWrite.Failed -> {
                snackbars.showSnackbar(now.message?.takeIf { it.isNotBlank() } ?: refused)
                viewModel.settle()
            }
            else -> Unit
        }
    }

    val editing =
        (page as? AddressPage.Edit)?.let { edit ->
            addresses.firstOrNull { it.identityId == edit.identityId }
        }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = PlMailTheme.colors.surface,
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = PlMailTheme.colors.surface,
                        titleContentColor = PlMailTheme.colors.ink,
                        navigationIconContentColor = PlMailTheme.colors.inkSoft,
                        actionIconContentColor = PlMailTheme.colors.inkSoft,
                    ),
                title = {
                    Column {
                        Text(
                            stringResource(
                                when (page) {
                                    AddressPage.Add -> R.string.addresses_add
                                    is AddressPage.Edit -> R.string.addresses_edit
                                    AddressPage.List -> R.string.addresses_title
                                }
                            )
                        )
                        Text(
                            text = accountName,
                            style = MaterialTheme.typography.bodySmall,
                            color = PlMailTheme.colors.inkMuted,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    if (page == AddressPage.List) {
                        IconButton(onClick = { page = AddressPage.Add }) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = stringResource(R.string.addresses_add),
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
                    .padding(
                        horizontal = PlMailTheme.spacing.gutter,
                        vertical = PlMailTheme.spacing.medium,
                    ),
            verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
        ) {
            when {
                page == AddressPage.Add ->
                    AddressEditor(
                        address = null,
                        isSaving = write == AddressWrite.Saving,
                        onSave = { email, name, signature, _ ->
                            viewModel.add(email, name, signature.orEmpty())
                        },
                        onRemove = {},
                    )
                editing != null ->
                    // Keyed, so a different address starts from its own fields.
                    androidx.compose.runtime.key(editing.identityId) {
                        AddressEditor(
                            address = editing,
                            isSaving = write == AddressWrite.Saving,
                            onSave = { _, name, signature, bcc ->
                                viewModel.save(editing, name, signature, bcc)
                            },
                            onRemove = { viewModel.remove(editing) },
                        )
                    }
                else -> AddressList(addresses, onOpen = { page = AddressPage.Edit(it.identityId) })
            }
        }
    }
}

@Composable
private fun AddressList(addresses: List<SendingAddress>, onOpen: (SendingAddress) -> Unit) {
    Note(text = stringResource(R.string.addresses_explains), tone = PaneTone.INFO)

    addresses.forEachIndexed { index, address ->
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .clickable { onOpen(address) }
                    .padding(vertical = PlMailTheme.spacing.small)
        ) {
            Text(
                text = address.name.ifBlank { address.email },
                style = MaterialTheme.typography.bodyLarge,
                color = PlMailTheme.colors.ink,
            )
            if (address.name.isNotBlank()) {
                Text(
                    text = address.email,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = PlMailTheme.colors.inkFaint,
                )
            }
            Text(
                text =
                    signatureText(address.htmlSignature).ifBlank {
                        stringResource(R.string.addresses_no_signature)
                    },
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (address.bcc.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.addresses_bcc, address.bcc.joinToString(", ")),
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkMuted,
                )
            }
        }

        if (index != addresses.lastIndex) PlMailDivider()
    }
}

/**
 * The name, the signature and, for a new one, the address.
 *
 * [onSave] gets the signature as HTML only when it was changed, and null otherwise: the editor
 * cannot be trusted to give back the server's HTML character for character, and a name edit must
 * not quietly rewrite a signature somebody made on the web.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddressEditor(
    address: SendingAddress?,
    isSaving: Boolean,
    onSave: (email: String, name: String, htmlSignature: String?, bcc: BccEdit?) -> Unit,
    onRemove: () -> Unit,
) {
    var email by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf(address?.name.orEmpty()) }
    var isConfirmingRemove by remember { mutableStateOf(false) }
    var inheritsBcc by rememberSaveable { mutableStateOf(address?.bccInherited ?: true) }
    var ownBcc by rememberSaveable {
        mutableStateOf(
            address?.takeIf { it.bccInherited == false }?.bcc.orEmpty().joinToString(", ")
        )
    }

    val signature = rememberRichTextState()
    val untouched =
        remember(address) {
            RichTextState().apply { setHtml(address?.htmlSignature.orEmpty()) }.signatureHtml()
        }
    LaunchedEffect(address?.identityId) { signature.setHtml(address?.htmlSignature.orEmpty()) }

    if (address == null) {
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text(stringResource(R.string.addresses_email)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        Fact(
            label = stringResource(R.string.addresses_email),
            value = address.email,
            isMonospace = true,
        )
    }

    OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text(stringResource(R.string.addresses_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    // Editable where the server says whether it is the account's (#931): its
    // three states are this switch and this field. Shown only, elsewhere.
    if (address?.bccInherited != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.addresses_bcc_label),
                    style = MaterialTheme.typography.bodyLarge,
                    color = PlMailTheme.colors.ink,
                )
                Text(
                    text = stringResource(R.string.addresses_bcc_inherit),
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkMuted,
                )
            }
            Switch(checked = inheritsBcc, onCheckedChange = { inheritsBcc = it })
        }

        if (inheritsBcc) {
            if (address.bccInherited == true && address.bcc.isNotEmpty()) {
                Text(
                    text = address.bcc.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = PlMailTheme.colors.inkSoft,
                )
            }
        } else {
            OutlinedTextField(
                value = ownBcc,
                onValueChange = { ownBcc = it },
                label = { Text(stringResource(R.string.addresses_bcc_own)) },
                supportingText = { Text(stringResource(R.string.addresses_bcc_own_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else if (address != null && address.bcc.isNotEmpty()) {
        Fact(
            label = stringResource(R.string.addresses_bcc_label),
            value = address.bcc.joinToString(", "),
            isMonospace = true,
        )
        Text(
            text = stringResource(R.string.addresses_bcc_on_web),
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.inkMuted,
        )
    }

    OutlinedRichTextEditor(
        state = signature,
        label = { Text(stringResource(R.string.addresses_signature)) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
    )

    Row(horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small)) {
        Button(
            enabled = !isSaving && (address != null || email.contains('@')),
            onClick = {
                val html = signature.signatureHtml()
                onSave(
                    email,
                    name,
                    html.takeIf { address == null || it != untouched },
                    address?.bccInherited?.let { BccEdit(inheritsBcc, bccList(ownBcc)) },
                )
            },
        ) {
            Text(stringResource(R.string.addresses_save))
        }

        if (address?.mayDelete == true) {
            TextButton(enabled = !isSaving, onClick = { isConfirmingRemove = true }) {
                Text(stringResource(R.string.addresses_remove), color = PlMailTheme.colors.danger)
            }
        }
    }

    if (isConfirmingRemove && address != null) {
        AlertDialog(
            onDismissRequest = { isConfirmingRemove = false },
            title = { Text(stringResource(R.string.addresses_remove_title, address.email)) },
            text = { Text(stringResource(R.string.addresses_remove_explains)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingRemove = false
                        onRemove()
                    }
                ) {
                    Text(
                        stringResource(R.string.addresses_remove),
                        color = PlMailTheme.colors.danger,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { isConfirmingRemove = false }) {
                    Text(stringResource(R.string.addresses_cancel))
                }
            },
        )
    }
}

/** The addresses typed into the Bcc field, however they were separated, each once. */
internal fun bccList(typed: String): List<String> =
    typed
        .split(',', ';', ' ', '\n')
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
        .distinct()

/** The editor's HTML, or empty for a signature with no text in it. */
private fun RichTextState.signatureHtml(): String =
    if (annotatedString.text.isBlank()) "" else toHtml()

/** A signature's words, for a line in the list. */
internal fun signatureText(html: String): String =
    html
        .replace(Regex("<(br|/p|/div)[^>]*>", RegexOption.IGNORE_CASE), " ")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("\\s+"), " ")
        .trim()
