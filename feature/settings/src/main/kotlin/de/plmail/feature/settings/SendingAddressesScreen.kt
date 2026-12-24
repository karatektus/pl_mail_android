package de.plmail.feature.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohamedrejeb.richeditor.model.RichTextState
import com.mohamedrejeb.richeditor.model.rememberRichTextState
import com.mohamedrejeb.richeditor.ui.material3.OutlinedRichTextEditor
import de.plmail.core.data.SendingAddress
import de.plmail.core.designsystem.PlMailTheme

/** Which page of the screen is open. */
private sealed interface AddressPage {
    data object List : AddressPage

    data class Edit(val identityId: String) : AddressPage

    data object Add : AddressPage
}

/**
 * Whom every mail sent from an address is copied to (#219), and where answers to it go (#264): the
 * three states each can be in.
 */
internal enum class ListChoice {
    ACCOUNT,
    OWN,
    NONE;

    companion object {
        fun of(inherited: Boolean?, list: List<String>): ListChoice =
            when {
                inherited != false -> ACCOUNT
                list.isEmpty() -> NONE
                else -> OWN
            }
    }
}

/**
 * One account's sending addresses, their names and signatures (#119, #219), as a recipient sees
 * them, and saved where the web reads them: a signature changed here is the one the browser signs
 * with.
 */
@Composable
fun SendingAddressesScreen(
    accountKey: String,
    accountName: String,
    accountColor: Color,
    onBack: () -> Unit,
    viewModel: SendingAddressesViewModel = hiltViewModel(),
) {
    LaunchedEffect(accountKey) { viewModel.open(accountKey) }

    val addresses by viewModel.list.collectAsStateWithLifecycle()
    val write by viewModel.write.collectAsStateWithLifecycle()
    val maySign by viewModel.maySign.collectAsStateWithLifecycle()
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
    val isSaving = write == AddressWrite.Saving

    when {
        page == AddressPage.Add ->
            AddressAddPage(
                accountName = accountName,
                suggestedName = addresses.firstOrNull { it.name.isNotBlank() }?.name.orEmpty(),
                isSaving = isSaving,
                maySign = maySign,
                snackbars = snackbars,
                onSave = { email, name, signature -> viewModel.add(email, name, signature) },
                onClose = close,
            )
        editing != null ->
            // Keyed, so a different address starts from its own fields.
            androidx.compose.runtime.key(editing.identityId) {
                AddressEditPage(
                    address = editing,
                    accountColor = accountColor,
                    isSaving = isSaving,
                    maySign = maySign,
                    snackbars = snackbars,
                    onSave = { name, signature, bcc, replyTo ->
                        viewModel.save(editing, name, signature, bcc, replyTo)
                    },
                    onRemove = { viewModel.remove(editing) },
                    onBack = close,
                )
            }
        else ->
            AddressListPage(
                accountName = accountName,
                accountColor = accountColor,
                addresses = addresses,
                snackbars = snackbars,
                onOpen = { page = AddressPage.Edit(it.identityId) },
                onAdd = { page = AddressPage.Add },
                onBack = close,
            )
    }
}

/** The frame every page of the screen shares: a top bar, a scrolled body, a pinned foot. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddressFrame(
    title: String,
    subtitle: String?,
    snackbars: SnackbarHostState,
    navigation: @Composable () -> Unit,
    actions: @Composable () -> Unit = {},
    foot: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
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
                        navigationIconContentColor = PlMailTheme.colors.ink,
                        actionIconContentColor = PlMailTheme.colors.inkSoft,
                    ),
                title = {
                    Column {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        subtitle?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = PlMailTheme.colors.inkMuted,
                            )
                        }
                    }
                },
                navigationIcon = navigation,
                actions = { actions() },
            )
        },
    ) { insets ->
        Column(modifier = Modifier.fillMaxSize().padding(insets).imePadding()) {
            Column(
                modifier =
                    Modifier.weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(
                            horizontal = PlMailTheme.spacing.gutter,
                            vertical = PlMailTheme.spacing.small,
                        ),
                verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
                content = content,
            )
            foot?.let {
                Box(Modifier.fillMaxWidth().height(1.dp).background(PlMailTheme.colors.line))
                Box(
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(
                                horizontal = PlMailTheme.spacing.gutter,
                                vertical = PlMailTheme.spacing.medium,
                            )
                ) {
                    it()
                }
            }
        }
    }
}

@Composable
private fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack, modifier = Modifier.size(PlMailTheme.spacing.touchTarget)) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.back),
        )
    }
}

@Composable
private fun FootButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}

/** Every address as a recipient sees it: who it is from, and how it signs. */
@Composable
internal fun AddressListPage(
    accountName: String,
    accountColor: Color,
    addresses: List<SendingAddress>,
    snackbars: SnackbarHostState,
    onOpen: (SendingAddress) -> Unit,
    onAdd: () -> Unit,
    onBack: () -> Unit,
) {
    AddressFrame(
        title = stringResource(R.string.addresses_title),
        subtitle = accountName,
        snackbars = snackbars,
        navigation = { BackButton(onBack) },
    ) {
        Text(
            text = stringResource(R.string.addresses_lead),
            style = MaterialTheme.typography.bodyMedium,
            color = PlMailTheme.colors.inkMuted,
            modifier = Modifier.padding(horizontal = PlMailTheme.spacing.tiny),
        )

        if (addresses.isNotEmpty()) {
            Group {
                addresses.forEachIndexed { index, address ->
                    if (index > 0) {
                        Box(
                            Modifier.fillMaxWidth().height(1.dp).background(PlMailTheme.colors.line)
                        )
                    }
                    AddressCardRow(address, accountColor, onClick = { onOpen(address) })
                }
            }
        }

        AddRow(onClick = onAdd)
    }
}

@Composable
private fun AddressCardRow(address: SendingAddress, accountColor: Color, onClick: () -> Unit) {
    val signature = signatureLines(address.htmlSignature)

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = PlMailTheme.spacing.touchTarget + 8.dp)
                .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Sender(address.name.ifBlank { address.email }, accountColor, 36.dp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = address.name.ifBlank { address.email },
                    style = MaterialTheme.typography.bodyLarge,
                    color = PlMailTheme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!address.mayDelete) DefaultBadge()
            }
            if (address.name.isNotBlank()) {
                Text(
                    text = address.email,
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlMailTheme.colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (signature.isNotBlank()) {
                Quote(signature, modifier = Modifier.padding(top = 6.dp))
            }
            val extras =
                listOfNotNull(
                    stringResource(R.string.addresses_no_signature).takeIf { signature.isBlank() },
                    address.bcc
                        .takeIf { it.isNotEmpty() }
                        ?.let { stringResource(R.string.addresses_bcc, it.joinToString(", ")) },
                    address.replyTo
                        .takeIf { it.isNotEmpty() }
                        ?.let {
                            stringResource(R.string.addresses_reply_to, it.joinToString(", "))
                        },
                )
            if (extras.isNotEmpty()) {
                Text(
                    text = extras.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkFaint,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = PlMailTheme.colors.inkFaint,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
    }
}

/** A signature's words, set off like a quote in a mail. */
@Composable
private fun Quote(text: String, modifier: Modifier = Modifier) {
    val bar = PlMailTheme.colors.lineStrong
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = PlMailTheme.colors.inkSoft,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier =
            modifier
                .drawBehind {
                    drawRect(bar, size = size.copy(width = 2.dp.toPx()))
                }
                .padding(start = 10.dp),
    )
}

@Composable
private fun AddRow(onClick: () -> Unit) {
    val dash = PlMailTheme.colors.lineStrong
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 56.dp)
                .drawBehind {
                    drawRoundRect(
                        color = dash,
                        cornerRadius = CornerRadius(16.dp.toPx()),
                        style =
                            Stroke(
                                width = 1.dp.toPx(),
                                pathEffect =
                                    PathEffect.dashPathEffect(
                                        floatArrayOf(4.dp.toPx(), 3.dp.toPx())
                                    ),
                            ),
                    )
                }
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(Icons.Filled.Add, contentDescription = null, tint = PlMailTheme.colors.accent)
        Text(
            text = stringResource(R.string.addresses_add),
            style = MaterialTheme.typography.titleSmall,
            color = PlMailTheme.colors.accent,
        )
    }
}

/** A name's first letter on the account's colour, as a recipient's mail list draws it. */
@Composable
private fun Sender(name: String, color: Color, size: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier.size(size).background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.trim().take(1).uppercase(),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = PlMailTheme.colors.onAvatar,
        )
    }
}

/**
 * One address: what arrives, its name, its signature, and whom it copies.
 *
 * [onSave] gets the signature as HTML only when it was changed, and null otherwise: the editor
 * cannot be trusted to give back the server's HTML character for character, and a name edit must
 * not quietly rewrite a signature somebody made on the web.
 */
@Composable
internal fun AddressEditPage(
    address: SendingAddress,
    accountColor: Color,
    isSaving: Boolean,
    snackbars: SnackbarHostState,
    onSave: (name: String, htmlSignature: String?, bcc: ListEdit?, replyTo: ListEdit?) -> Unit,
    onRemove: () -> Unit,
    onBack: () -> Unit,
    /** False where the organisation sets the signature (#193). */
    maySign: Boolean = true,
) {
    var name by rememberSaveable { mutableStateOf(address.name) }
    var bccChoice by rememberSaveable {
        mutableStateOf(ListChoice.of(address.bccInherited, address.bcc))
    }
    var ownBcc by rememberSaveable {
        mutableStateOf(ownList(address.bccInherited, address.bcc))
    }
    var replyToChoice by rememberSaveable {
        mutableStateOf(ListChoice.of(address.replyToInherited, address.replyTo))
    }
    var ownReplyTo by rememberSaveable {
        mutableStateOf(ownList(address.replyToInherited, address.replyTo))
    }
    var isMenuOpen by remember { mutableStateOf(false) }
    var isConfirmingRemove by remember { mutableStateOf(false) }

    val signature = rememberRichTextState()
    val untouched =
        remember(address) {
            RichTextState().apply { setHtml(address.htmlSignature) }.signatureHtml()
        }
    LaunchedEffect(address.identityId) { signature.setHtml(address.htmlSignature) }

    AddressFrame(
        title = address.email,
        subtitle = null,
        snackbars = snackbars,
        navigation = { BackButton(onBack) },
        actions = {
            if (address.mayDelete) {
                Box {
                    IconButton(
                        onClick = { isMenuOpen = true },
                        modifier = Modifier.size(PlMailTheme.spacing.touchTarget),
                    ) {
                        Icon(Icons.Filled.MoreVert, stringResource(R.string.addresses_more))
                    }
                    DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(R.string.addresses_remove),
                                    color = PlMailTheme.colors.danger,
                                )
                            },
                            enabled = !isSaving,
                            onClick = {
                                isMenuOpen = false
                                isConfirmingRemove = true
                            },
                        )
                    }
                }
            }
        },
        foot = {
            FootButton(
                text = stringResource(R.string.addresses_save),
                enabled = !isSaving,
                onClick = {
                    val html = signature.signatureHtml()
                    onSave(
                        name,
                        html.takeIf { it != untouched },
                        address.bccInherited?.let { bccChoice.edit(ownBcc) },
                        address.replyToInherited?.let { replyToChoice.edit(ownReplyTo) },
                    )
                },
            )
        },
    ) {
        Preview(
            name = name.ifBlank { address.email },
            email = address.email,
            color = accountColor,
            signature = signature,
        )

        Field(stringResource(R.string.addresses_name)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                modifier = it.fillMaxWidth(),
            )
        }

        if (maySign) {
            Field(stringResource(R.string.addresses_signature)) { SignatureEditor(signature, it) }
        } else {
            Text(
                text = stringResource(R.string.addresses_signature_managed),
                style = MaterialTheme.typography.bodyMedium,
                color = PlMailTheme.colors.inkMuted,
            )
        }

        // Editable where the server says whether it is the account's (#931); shown only
        // elsewhere.
        if (address.bccInherited != null) {
            ListChooser(
                title = stringResource(R.string.addresses_bcc_choice),
                accountList = address.bcc.takeIf { address.bccInherited == true },
                choice = bccChoice,
                onChoice = { bccChoice = it },
                own = ownBcc,
                onOwn = { ownBcc = it },
                texts = BCC_TEXTS,
            )
        } else if (address.bcc.isNotEmpty()) {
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

        if (address.replyToInherited != null) {
            ListChooser(
                title = stringResource(R.string.addresses_reply_to_choice),
                accountList = address.replyTo.takeIf { address.replyToInherited == true },
                choice = replyToChoice,
                onChoice = { replyToChoice = it },
                own = ownReplyTo,
                onOwn = { ownReplyTo = it },
                texts = REPLY_TO_TEXTS,
            )
        }
    }

    if (isConfirmingRemove) {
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

/** What a recipient gets: the sender line, then the signature under the mail. */
@Composable
private fun Preview(name: String, email: String, color: Color, signature: RichTextState) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .background(PlMailTheme.colors.raised, RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.addresses_preview),
            style = MaterialTheme.typography.labelMedium,
            color = PlMailTheme.colors.inkMuted,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Sender(name, color, 32.dp)
            Column {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = PlMailTheme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = email,
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkMuted,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(PlMailTheme.colors.line))
        Text(text = "…", color = PlMailTheme.colors.inkFaint)
        if (signature.annotatedString.text.isNotBlank()) {
            Text(
                text = signature.annotatedString,
                style = MaterialTheme.typography.bodyMedium,
                color = PlMailTheme.colors.inkSoft,
            )
        } else {
            Text(
                text = stringResource(R.string.addresses_no_signature),
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkFaint,
            )
        }
    }
}

/** A label above its field. */
@Composable
private fun Field(label: String, content: @Composable (Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = PlMailTheme.colors.inkMuted,
            modifier = Modifier.padding(horizontal = PlMailTheme.spacing.tiny),
        )
        content(Modifier.semantics { contentDescription = label })
    }
}

/** The signature with bold, italic and underline above it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SignatureEditor(state: RichTextState, modifier: Modifier = Modifier) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .border(1.dp, PlMailTheme.colors.lineStrong, RoundedCornerShape(12.dp))
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .background(
                        PlMailTheme.colors.raised,
                        RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
                    )
                    .padding(horizontal = 4.dp)
        ) {
            IconButton(
                onClick = { state.toggleSpanStyle(BOLD) },
                modifier = Modifier.size(PlMailTheme.spacing.touchTarget),
            ) {
                Icon(Icons.Filled.FormatBold, stringResource(R.string.addresses_bold))
            }
            IconButton(
                onClick = { state.toggleSpanStyle(ITALIC) },
                modifier = Modifier.size(PlMailTheme.spacing.touchTarget),
            ) {
                Icon(Icons.Filled.FormatItalic, stringResource(R.string.addresses_italic))
            }
            IconButton(
                onClick = { state.toggleSpanStyle(UNDERLINE) },
                modifier = Modifier.size(PlMailTheme.spacing.touchTarget),
            ) {
                Icon(Icons.Filled.FormatUnderlined, stringResource(R.string.addresses_underline))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(PlMailTheme.colors.line))
        OutlinedRichTextEditor(
            state = state,
            modifier = modifier.fillMaxWidth().heightIn(min = 110.dp),
            colors =
                com.mohamedrejeb.richeditor.ui.material3.RichTextEditorDefaults
                    .outlinedRichTextEditorColors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                    ),
        )
    }
}

/** What [ListChooser] says about each choice, and over the field for a list of its own. */
private class ListTexts(
    @StringRes val account: Int,
    /** With the account's addresses in it, where it has some. */
    @StringRes val accountTo: Int,
    @StringRes val own: Int,
    @StringRes val none: Int,
    @StringRes val field: Int,
    @StringRes val fieldHint: Int,
)

private val BCC_TEXTS =
    ListTexts(
        account = R.string.addresses_bcc_same_hint,
        accountTo = R.string.addresses_bcc_same_hint_to,
        own = R.string.addresses_bcc_own_explains,
        none = R.string.addresses_bcc_none_explains,
        field = R.string.addresses_bcc_own,
        fieldHint = R.string.addresses_bcc_own_hint,
    )

private val REPLY_TO_TEXTS =
    ListTexts(
        account = R.string.addresses_reply_to_same_hint,
        accountTo = R.string.addresses_reply_to_same_hint_to,
        own = R.string.addresses_reply_to_own_explains,
        none = R.string.addresses_reply_to_none_explains,
        field = R.string.addresses_reply_to_own,
        fieldHint = R.string.addresses_reply_to_own_hint,
    )

private fun ownList(inherited: Boolean?, list: List<String>): String =
    if (inherited == false) list.joinToString(", ") else ""

private fun ListChoice.edit(own: String): ListEdit =
    ListEdit(
        inherit = this == ListChoice.ACCOUNT,
        own = if (this == ListChoice.OWN) addressList(own) else emptyList(),
    )

/** The account's list, the address's own, or none, each saying what it does. */
@Composable
private fun ListChooser(
    title: String,
    /** The account's list where the address follows it; null where that is not known here. */
    accountList: List<String>?,
    choice: ListChoice,
    onChoice: (ListChoice) -> Unit,
    own: String,
    onOwn: (String) -> Unit,
    texts: ListTexts,
) {
    Field(title) { _ ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(PlMailTheme.colors.raised, RoundedCornerShape(14.dp))
                        .padding(4.dp)
                        .selectableGroup()
            ) {
                listOf(
                        ListChoice.ACCOUNT to R.string.addresses_bcc_inherit,
                        ListChoice.OWN to R.string.addresses_bcc_own_short,
                        ListChoice.NONE to R.string.addresses_bcc_none,
                    )
                    .forEach { (option, label) ->
                        val isOn = option == choice
                        Box(
                            modifier =
                                Modifier.weight(1f)
                                    .heightIn(min = PlMailTheme.spacing.touchTarget)
                                    .background(
                                        if (isOn) PlMailTheme.colors.accentSoft
                                        else Color.Transparent,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .selectable(
                                        selected = isOn,
                                        role = Role.RadioButton,
                                        onClick = { onChoice(option) },
                                    ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(label),
                                style = MaterialTheme.typography.labelLarge,
                                color =
                                    if (isOn) PlMailTheme.colors.ink
                                    else PlMailTheme.colors.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
            }

            Text(
                text =
                    when (choice) {
                        ListChoice.ACCOUNT ->
                            if (accountList.isNullOrEmpty()) stringResource(texts.account)
                            else stringResource(texts.accountTo, accountList.joinToString(", "))
                        ListChoice.OWN -> stringResource(texts.own)
                        ListChoice.NONE -> stringResource(texts.none)
                    },
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
                modifier = Modifier.padding(horizontal = PlMailTheme.spacing.tiny),
            )

            if (choice == ListChoice.OWN) {
                OutlinedTextField(
                    value = own,
                    onValueChange = onOwn,
                    label = { Text(stringResource(texts.field)) },
                    supportingText = { Text(stringResource(texts.fieldHint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** A new address: which one, under what name, and a signature if wanted now. */
@Composable
internal fun AddressAddPage(
    accountName: String,
    suggestedName: String,
    isSaving: Boolean,
    snackbars: SnackbarHostState,
    onSave: (email: String, name: String, htmlSignature: String) -> Unit,
    onClose: () -> Unit,
    startWithSignature: Boolean = false,
    maySign: Boolean = true,
) {
    var email by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf(suggestedName) }
    var isSigning by rememberSaveable { mutableStateOf(startWithSignature) }
    val signature = rememberRichTextState()

    AddressFrame(
        title = stringResource(R.string.addresses_new),
        subtitle = null,
        snackbars = snackbars,
        navigation = {
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(PlMailTheme.spacing.touchTarget),
            ) {
                Icon(Icons.Filled.Close, stringResource(R.string.addresses_close))
            }
        },
        foot = {
            FootButton(
                text = stringResource(R.string.addresses_add_button),
                enabled = !isSaving && email.contains('@'),
                onClick = { onSave(email, name, signature.signatureHtml()) },
            )
        },
    ) {
        Field(stringResource(R.string.addresses_email)) {
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                placeholder = { Text("name@example.org") },
                supportingText = {
                    Text(stringResource(R.string.addresses_email_hint, accountName))
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = it.fillMaxWidth(),
            )
        }

        Field(stringResource(R.string.addresses_name)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                supportingText =
                    if (suggestedName.isNotBlank() && name == suggestedName) {
                        { Text(stringResource(R.string.addresses_name_prefilled)) }
                    } else null,
                singleLine = true,
                modifier = it.fillMaxWidth(),
            )
        }

        if (!maySign) {
            // The organisation's, which every address of the person's gets.
        } else if (isSigning) {
            Field(stringResource(R.string.addresses_signature)) { SignatureEditor(signature, it) }
        } else {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(PlMailTheme.colors.raised, RoundedCornerShape(16.dp))
                        .clickable { isSigning = true }
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    Icons.Outlined.Edit,
                    contentDescription = null,
                    tint = PlMailTheme.colors.accent,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.addresses_add_signature),
                        style = MaterialTheme.typography.bodyLarge,
                        color = PlMailTheme.colors.ink,
                    )
                    Text(
                        text = stringResource(R.string.addresses_add_signature_later),
                        style = MaterialTheme.typography.bodySmall,
                        color = PlMailTheme.colors.inkMuted,
                    )
                }
            }
        }
    }
}

private val BOLD = androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)
private val ITALIC =
    androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
private val UNDERLINE =
    androidx.compose.ui.text.SpanStyle(
        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline
    )

/** The addresses typed into a Bcc or Reply-To field, however they were separated, each once. */
internal fun addressList(typed: String): List<String> =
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

/** A signature's words line by line, for the quote in the list. */
internal fun signatureLines(html: String): String =
    html
        .split(Regex("<(br|/p|/div)[^>]*>", RegexOption.IGNORE_CASE))
        .map(::signatureText)
        .filter { it.isNotEmpty() }
        .joinToString("\n")
