package de.plmail.feature.compose

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.rememberAsyncImagePainter
import com.mohamedrejeb.richeditor.annotation.ExperimentalRichTextApi
import com.mohamedrejeb.richeditor.model.ImageData
import com.mohamedrejeb.richeditor.model.ImageLoader
import com.mohamedrejeb.richeditor.model.LocalImageLoader
import com.mohamedrejeb.richeditor.model.rememberRichTextState
import com.mohamedrejeb.richeditor.ui.material3.RichTextEditor
import com.mohamedrejeb.richeditor.ui.material3.RichTextEditorDefaults
import de.plmail.core.data.DraftImageUri
import de.plmail.core.data.EncryptionPlan
import de.plmail.core.data.ImageScaler
import de.plmail.core.data.ImageSize
import de.plmail.core.data.StagedAttachment
import de.plmail.core.designsystem.PaneTone
import de.plmail.core.designsystem.PlMailDivider
import de.plmail.core.designsystem.PlMailPane
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.feature.compose.templates.TemplatePickerSheet
import de.plmail.jmap.mail.DraftComposer
import java.time.Instant

/**
 * Writing a message.
 *
 * The screen is deliberately plain: a From row that is always visible, address lines, a subject, a
 * body, and the quoted original behind a chip. Everything expensive — uploading, saving, the undo
 * window — happens outside it, which is what lets Send close the screen instantly.
 *
 * Reached through [ComposeHost], which decides whether this fills the window or floats in it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalRichTextApi::class)
@Composable
fun ComposeScreen(
    request: ComposeRequest,
    onClose: () -> Unit,
    /**
     * The window insets this screen is responsible for avoiding.
     *
     * A parameter rather than a default, because the answer genuinely differs: full screen, the app
     * bar has to clear the status bar itself; inside the dialog presentation, the pane is already
     * sized well clear of it and applying the insets again would open a band of dead space under
     * the dialog's own title. That second application is a real defect this app has already shipped
     * once, at the top of the inbox, so it is spelled out rather than inherited.
     */
    contentInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    viewModel: ComposeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val strings = composeStrings()
    val snackbars = remember { SnackbarHostState() }
    val body = rememberRichTextState()

    var isChoosingWhen by remember { mutableStateOf(false) }
    var isChoosingSource by remember { mutableStateOf(false) }
    var isPickingExactTime by remember { mutableStateOf(false) }

    // Open, until the message itself is being written. Saveable because a
    // rotation must not throw the user back to four rows of header over three
    // lines of the paragraph they were in the middle of.
    var isHeaderExpanded by rememberSaveable { mutableStateOf(true) }

    // Whether the user is working on the message rather than on the envelope.
    // Not saved: focus is not restored across a process death either, so a
    // remembered `true` would draw a formatting bar for a field nobody is in.
    var isWritingBody by remember { mutableStateOf(false) }

    LaunchedEffect(request) { viewModel.open(request, strings) }

    // While it is in front: a reply left lying is not being written.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.answeringIn, lifecycle) {
        state.answeringIn?.let { conversation ->
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.beReplying(conversation)
            }
        }
    }

    // One direction only. The editor owns the text; the ViewModel is told about
    // it. Writing state back into the editor on every recomposition would move
    // the cursor to the end of the line on every keystroke, which is the classic
    // way a Compose text field becomes unusable.
    LaunchedEffect(body.annotatedString) {
        // Enter on an empty last line of a quote leaves it, as on the web (#292).
        WriterQuotes.leaveOnEmptyLine(body)
        viewModel.setBody(WriterQuotes.fromEditor(body.toHtml()))
    }

    // The other direction, and only when the ViewModel has put a body into
    // the draft: a reopened draft, shared text. Counted rather than compared,
    // and the count saved, so a rotation does not load the same body over
    // what has been typed since.
    var loadedBody by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(state.bodyLoads) {
        if (state.bodyLoads != loadedBody) {
            body.setHtml(WriterQuotes.toEditor(state.draft.bodyHtml))
            loadedBody = state.bodyLoads
        }
    }

    // A template the ViewModel rendered: into the editor at the caret. An empty
    // message is replaced by it; a line with writing on it gets it below.
    LaunchedEffect(state.pendingInsert) {
        val edit = state.pendingInsert ?: return@LaunchedEffect

        if (body.annotatedString.text.isBlank()) {
            body.setHtml(WriterQuotes.toEditor(edit.html))
        } else {
            body.insertHtmlAfterSelection("<p></p>" + WriterQuotes.toEditor(edit.html))
        }

        viewModel.inserted(edit.serial)
    }

    // To gained somebody who can answer a template's open placeholders.
    LaunchedEffect(state.pendingFill) {
        val fill = state.pendingFill ?: return@LaunchedEffect

        de.plmail.feature.compose.templates.TemplateMarkup.fill(body.toHtml(), fill.values)?.let {
            body.setHtml(it)
        }

        viewModel.filled(fill.serial)
    }

    state.attachPicker?.let { browsing ->
        AttachFromSheet(
            picker = browsing,
            onOpenFolder = viewModel::openFolder,
            onUp = viewModel::folderUp,
            onToggle = viewModel::toggleFile,
            onLoadMore = viewModel::loadMoreFiles,
            onAttach = viewModel::attachChosen,
            onDismiss = viewModel::closeAttachPicker,
            onShortcut = viewModel::openShortcut,
            onQuery = viewModel::typeQuery,
            onSearch = viewModel::search,
            onMonth = viewModel::jumpToMonth,
        )
    }

    state.templatePicker?.let { picker ->
        val untitled = stringResource(R.string.template_untitled)

        TemplatePickerSheet(
            picker = picker,
            accountId =
                picker.library
                    ?.accounts
                    ?.firstOrNull { it.accountKey == state.draft.accountKey }
                    ?.accountId,
            onPick = viewModel::insertTemplate,
            onSaveMessage = { viewModel.saveAsTemplate(untitled) },
            onDismiss = viewModel::closeTemplates,
        )
    }

    state.confirmOpenPlaceholders?.let {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = viewModel::keepEditing,
            title = { Text(stringResource(R.string.template_open_title)) },
            text = { Text(stringResource(R.string.template_open_text)) },
            confirmButton = {
                TextButton(onClick = { viewModel.sendAnyway(onClose) }) {
                    Text(stringResource(R.string.template_open_send))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::keepEditing) {
                    Text(stringResource(R.string.template_open_edit))
                }
            },
        )
    }

    state.savedAsTemplate?.let { name ->
        val message = stringResource(R.string.template_saved, name)

        LaunchedEffect(name) {
            snackbars.showMessage(message)
            viewModel.dismissSavedAsTemplate()
        }
    }

    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            viewModel.attachPicked(uris)
        }

    // Images into the text, at the caret (#153), from the photo picker.
    val imagePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris
            ->
            viewModel.insertImages(uris)
        }

    state.writingHelp?.let { help ->
        WritingHelpSheet(
            help = help,
            tasks = state.writingTasks,
            onTask = viewModel::write,
            onNote = viewModel::editWritingNote,
            onStop = viewModel::stopWriting,
            onAccept = viewModel::acceptWriting,
            onDismiss = viewModel::closeWritingHelp,
        )
    }

    // A rewrite replaced the draft: one tap puts it back.
    state.replacedBody?.let { before ->
        val message = stringResource(R.string.compose_ai_replaced)
        val undo = stringResource(R.string.compose_ai_undo)

        LaunchedEffect(before) {
            snackbars.currentSnackbarData?.dismiss()
            val result =
                snackbars.showSnackbar(
                    message = message,
                    actionLabel = undo,
                    duration = SnackbarDuration.Long,
                )
            if (result == SnackbarResult.ActionPerformed) viewModel.undoWriting()
            else viewModel.writingUndoShown()
        }
    }

    state.error?.let { error ->
        val message = error.text()

        LaunchedEffect(error) {
            snackbars.showMessage(message)
            viewModel.dismissError()
        }
    }

    // Back saves rather than discards, matching every other mail client: the
    // alternative loses work on a gesture people make by accident.
    BackHandler { viewModel.close(onClose) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = contentInsets,
        // Above the keyboard: the composer is used with it open, and an Undo hidden behind it
        // times out unseen.
        snackbarHost = { SnackbarHost(snackbars, modifier = Modifier.imePadding()) },
        topBar = {
            ComposeTopBar(
                windowInsets =
                    contentInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
                canSend = !state.isUnopenable,
                onBack = { viewModel.close(onClose) },
                onWritingHelp =
                    viewModel::openWritingHelp.takeIf { state.writingTasks.isNotEmpty() },
                onInsertImage = {
                    imagePicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                // Straight to the phone's files where there is nothing else
                // to attach from, so the common case stays one tap (#176).
                onAttach = {
                    if (state.attachSources.isEmpty()) picker.launch(arrayOf("*/*"))
                    else isChoosingSource = true
                },
                attachMenu = {
                    AttachSourceMenu(
                        isOpen = isChoosingSource,
                        sources = state.attachSources,
                        onDismiss = { isChoosingSource = false },
                        onPhone = {
                            isChoosingSource = false
                            picker.launch(arrayOf("*/*"))
                        },
                        onSource = {
                            isChoosingSource = false
                            viewModel.openAttachFrom(it)
                        },
                    )
                },
                onSend = { viewModel.send(onClose) },
                encryption =
                    if (state.encryption.available) {
                        {
                            // The panel is anchored to the lock it opens from.
                            Box {
                                EncryptButton(
                                    isEncrypting = state.encryption.encrypt,
                                    onClick = viewModel::toggleEncryption,
                                )

                                RecipientPolicyPanel(
                                    isOpen = state.isPolicyPanelOpen,
                                    recipients = state.policyRecipients,
                                    onDismiss = viewModel::closePolicyPanel,
                                    onChoose = viewModel::setRecipientPolicy,
                                )
                            }
                        }
                    } else {
                        null
                    },
                overflow = {
                    // A Box, so the send-later presets are anchored under the
                    // overflow button they were opened from, where the finger
                    // already is.
                    Box {
                        OverflowMenu(
                            canSchedule = state.canScheduleSend,
                            hasTemplates = state.hasTemplates,
                            signing = state.encryption.takeIf { state.offersSigning },
                            onToggleSigning = viewModel::toggleSigning,
                            onTemplates = viewModel::openTemplates,
                            onSendLater = { isChoosingWhen = true },
                            onDiscard = { viewModel.discard(onClose) },
                        )

                        SendLaterMenu(
                            isOpen = isChoosingWhen,
                            latest = state.latestSendAt(Instant.now()),
                            onDismiss = { isChoosingWhen = false },
                            onChosen = { at -> viewModel.sendLater(at, onClose) },
                            onPickExact = { isPickingExactTime = true },
                        )
                    }
                },
            )
        },
    ) { insets ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }

            return@Scaffold
        }

        if (isPickingExactTime) {
            SendLaterPicker(
                latest = state.latestSendAt(Instant.now()),
                onDismiss = { isPickingExactTime = false },
                onChosen = { at ->
                    isPickingExactTime = false
                    viewModel.sendLater(at, onClose)
                },
            )
        }

        // The frame: everything between the app bar and the keyboard. It does not
        // scroll -- the column inside it does -- so that the formatting bar can
        // be pinned to the bottom of it. See `Formatting`.
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .padding(insets)
                    // Consumed before the keyboard is paid for, because the
                    // Scaffold hands its insets out as padding without marking
                    // them spent. Without this, `imePadding` would add the whole
                    // IME height on top of a navigation-bar inset the padding
                    // above has already applied, and the message would sit a
                    // navigation bar clear of the keys.
                    .consumeWindowInsets(insets)
                    // Here and not on the Scaffold, which is the whole of the
                    // top-bar fix: the app bar is outside this Column, so it
                    // does not move when the keyboard opens. Only the space
                    // below it gets shorter.
                    .imePadding()
        ) {
            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                state.scheduled?.let { scheduled ->
                    ScheduledBanner(
                        sendAt = scheduled.sendAt,
                        onCancel = viewModel::cancelSchedule,
                    )
                    PlMailDivider()
                }

                ComposeHeader(
                    state = state,
                    isExpanded = isHeaderExpanded,
                    onExpandedChange = {
                        isHeaderExpanded = it
                        if (it) isWritingBody = false
                    },
                    onIdentity = viewModel::setIdentity,
                    onTypedSender = viewModel::setTypedSender,
                    onRefreshIdentities = viewModel::refreshIdentities,
                    onTo = viewModel::setTo,
                    onCc = viewModel::setCc,
                    onBcc = viewModel::setBcc,
                    onReplyTo = viewModel::setReplyTo,
                    onShowReplyTo = viewModel::showReplyTo,
                    onSubject = viewModel::setSubject,
                    onShowCopyFields = viewModel::showCopyFields,
                    onQueryChanged = viewModel::suggest,
                    onRejected = viewModel::reportNotAnAddress,
                )

                EncryptionHint(state.encryption)

                PlMailDivider()

                // Files only: an image in the text is shown in the text (#153).
                val attached = state.draft.attachments.filterNot { it.isInline }

                if (attached.isNotEmpty()) {
                    Attachments(attachments = attached, onRemove = viewModel::detach)
                }

                // As soon as there is an image this phone can make smaller (#100), in the
                // text or attached.
                if (
                    state.draft.attachments.any {
                        it.uri != null && ImageScaler.isScalable(it.originalType)
                    }
                ) {
                    ImageSizeChoice(
                        size = state.draft.imageSize,
                        total = state.attachmentsTotal,
                        onChoose = viewModel::setImageSize,
                    )
                }

                // The text's images are `cid:` references, resolved here to the file this
                // phone holds or to the part already on the server (#153).
                val images =
                    remember(state.draft.attachments, state.draft.accountKey) {
                        DraftImageLoader(state.draft.accountKey, state.draft.attachments)
                    }

                CompositionLocalProvider(LocalImageLoader provides images) {
                    var bodyLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
                    val quoteBar = PlMailTheme.colors.inkFaint
                    val bodyPadding = RichTextEditorDefaults.richTextEditorWithoutLabelPadding()

                    RichTextEditor(
                        state = body,
                        placeholder = { Text(stringResource(R.string.compose_body_hint)) },
                        contentPadding = bodyPadding,
                        onTextLayout = { bodyLayout = it },
                        // Its own defaults draw the Material filled-field container --
                        // a grey block behind the message, which turns "write" into
                        // "fill in". The editor is the page here, so it takes the page.
                        colors =
                            RichTextEditorDefaults.richTextEditorColors(
                                containerColor = PlMailTheme.colors.surface,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                disabledIndicatorColor = Color.Transparent,
                                cursorColor = PlMailTheme.colors.accent,
                                placeholderColor = PlMailTheme.colors.fieldPlaceholder,
                                textColor = PlMailTheme.colors.ink,
                            ),
                        modifier =
                            Modifier.fillMaxWidth()
                                .heightIn(min = 240.dp)
                                .drawQuoteBars(body, { bodyLayout }, bodyPadding, quoteBar)
                                .onFocusChanged { focus ->
                                    // Set here and cleared only when the header opens --
                                    // never on losing focus. Tapping Bold may take focus off
                                    // the editor, and a bar that hid itself the instant it
                                    // was used would be worse than one drawn over the
                                    // message. Opening the header is the honest signal that
                                    // the user has gone back to the envelope.
                                    if (focus.isFocused) isWritingBody = true

                                    // Folded when the message itself takes the cursor, and
                                    // on nothing else -- not on the keyboard appearing,
                                    // which also happens when the user taps To. And never
                                    // over an empty To line: there is nothing to summarise
                                    // yet, and hiding the field somebody has still to fill
                                    // in would be the worst moment to save four rows.
                                    if (focus.isFocused && state.draft.hasRecipients) {
                                        isHeaderExpanded = false
                                    }
                                },
                    )
                }

                if (state.signatureHtml.isNotBlank()) {
                    Signature(html = state.signatureHtml, onRemove = viewModel::removeSignature)
                }

                if (state.quotedHtml.isNotBlank()) {
                    Quote(
                        isExpanded = state.isQuoteExpanded,
                        html = state.quotedHtml,
                        onToggle = viewModel::toggleQuote,
                        onRemove = viewModel::removeQuote,
                    )
                }

                SaveState(isSaved = state.isSaved, hasId = state.draft.emailId != null)
            }

            // Pinned to the bottom of the frame, which `imePadding` has already put
            // above the keyboard.
            //
            // It used to sit inside the scroller, directly over the message. That is
            // the one place it cannot be: Android's own selection toolbar -- Cut,
            // Copy, Paste -- is a floating window that appears *at the selection*,
            // and selecting a word to make it bold puts it squarely over the bold
            // button. People reported cutting a word instead of emboldening it,
            // which is exactly what the layout invited. Down here the two never
            // occupy the same space, because the selection is in the text and this
            // is against the keys.
            //
            // Drawn only while the cursor is in the message. Formatting controls
            // over an address field are four buttons that would do nothing, and the
            // room they cost is the room the suggestions list wants.
            if (isWritingBody) {
                PlMailDivider()
                Formatting(
                    state = body,
                    onTemplates = viewModel::openTemplates.takeIf { state.hasTemplates },
                )
            }
        }
    }
}

/**
 * What this draft is already waiting for.
 *
 * Shown only for a schedule *this device* recorded, because a held submission has no server-side
 * row to read back — `EmailSubmission/get` answers `notFound` until the mail has actually gone. So
 * the absence of this bar is not a promise that nothing is scheduled, and it never claims to be.
 */
@Composable
private fun ScheduledBanner(sendAt: Long, onCancel: () -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(
                    horizontal = PlMailTheme.spacing.medium,
                    vertical = PlMailTheme.spacing.small,
                ),
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Schedule, contentDescription = null)

        Text(
            text =
                stringResource(
                    R.string.compose_scheduled_for,
                    java.time.Instant.ofEpochMilli(sendAt).asWhen(),
                ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )

        TextButton(onClick = onCancel) { Text(stringResource(R.string.compose_cancel_schedule)) }
    }
}

@Composable
private fun Attachments(attachments: List<StagedAttachment>, onRemove: (StagedAttachment) -> Unit) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .padding(
                    horizontal = PlMailTheme.spacing.medium,
                    vertical = PlMailTheme.spacing.tiny,
                ),
        verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.tiny),
    ) {
        attachments.forEach { attachment ->
            InputChip(
                selected = false,
                onClick = { onRemove(attachment) },
                label = {
                    // The size beside the name, because the interesting failure
                    // is a 40MB video the server will refuse, and that has to be
                    // visible before Send rather than after.
                    Text("${attachment.name} · ${attachment.size.asFileSize()}")
                },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription =
                            stringResource(R.string.compose_remove_attachment, attachment.name),
                    )
                },
            )
        }
    }
}

/**
 * The size the message's images go out at (#100), and what the attachments come to at it: the
 * reason to pick one is a message that would otherwise be too big to send.
 */
@Composable
private fun ImageSizeChoice(size: ImageSize, total: Long?, onChoose: (ImageSize) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PlMailTheme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.compose_image_size),
            style = MaterialTheme.typography.bodyMedium,
            color = PlMailTheme.colors.inkMuted,
        )

        Box {
            TextButton(onClick = { isOpen = true }) { Text(stringResource(size.label())) }

            DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
                ImageSize.entries.forEach { choice ->
                    DropdownMenuItem(
                        text = { Text(stringResource(choice.label())) },
                        onClick = {
                            isOpen = false
                            onChoose(choice)
                        },
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))

        Text(
            text =
                total?.let { stringResource(R.string.compose_attachments_total, it.asFileSize()) }
                    ?: "…",
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.inkMuted,
        )
    }
}

private fun ImageSize.label(): Int =
    when (this) {
        ImageSize.ORIGINAL -> R.string.compose_image_original
        ImageSize.LARGE -> R.string.compose_image_large
        ImageSize.MEDIUM -> R.string.compose_image_medium
        ImageSize.SMALL -> R.string.compose_image_small
    }

/**
 * The sign-off this message will carry, under what is being typed.
 *
 * Shown, because a signature nobody can see is one nobody can check or take off — which is how mail
 * from the phone went out unsigned without anyone noticing (#3). As text rather than rendered, for
 * the reason [Quote] gives, and not editable here: it is changed on the web, per address.
 */
@Composable
private fun Signature(html: String, onRemove: () -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(start = PlMailTheme.spacing.medium, end = PlMailTheme.spacing.tiny),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = html.strippedOfTags(),
            style = MaterialTheme.typography.bodyMedium,
            color = PlMailTheme.colors.inkMuted,
            modifier = Modifier.weight(1f).padding(vertical = PlMailTheme.spacing.small),
        )

        IconButton(onClick = onRemove) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(R.string.compose_remove_signature),
            )
        }
    }
}

/**
 * The quoted original, collapsed.
 *
 * Not in the editor, and not expanded by default. A thread of thirty messages would otherwise open
 * the composer scrolled past the end of what the user is writing.
 */
@Composable
private fun Quote(
    isExpanded: Boolean,
    html: String,
    onToggle: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(
                    horizontal = PlMailTheme.spacing.medium,
                    vertical = PlMailTheme.spacing.small,
                ),
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = isExpanded,
            onClick = onToggle,
            label = { Text(stringResource(R.string.compose_quoted_text)) },
        )

        AssistChip(
            onClick = onRemove,
            label = { Text(stringResource(R.string.compose_remove_quote)) },
            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
        )
    }

    if (isExpanded) {
        // Plain text rather than a WebView. This is the user's own outgoing
        // message being previewed, not someone else's mail being rendered, and
        // a second WebView on this screen would fight the editor for focus and
        // the IME.
        PlMailPane(
            tone = PaneTone.SUNKEN,
            modifier =
                Modifier.fillMaxWidth()
                    .padding(horizontal = PlMailTheme.spacing.medium)
                    .padding(bottom = PlMailTheme.spacing.medium),
        ) {
            Text(
                text = html.strippedOfTags(),
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
                modifier = Modifier.fillMaxWidth().padding(PlMailTheme.spacing.medium),
            )
        }
    }
}

@Composable
private fun SaveState(isSaved: Boolean, hasId: Boolean) {
    if (!hasId) return

    Text(
        text = stringResource(if (isSaved) R.string.compose_saved else R.string.compose_saving),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/**
 * Discard, and "Send later" where the server offers it.
 *
 * The schedule entry is absent rather than disabled on an instance whose `maxDelayedSend` is zero.
 * A greyed-out control is a promise that the feature exists somewhere in the settings; it does not,
 * and nothing the user can do on this phone would turn it on.
 */
@Composable
private fun OverflowMenu(
    canSchedule: Boolean,
    hasTemplates: Boolean,
    signing: EncryptionPlan?,
    onToggleSigning: () -> Unit,
    onTemplates: () -> Unit,
    onSendLater: () -> Unit,
    onDiscard: () -> Unit,
) {
    var isOpen by remember { mutableStateOf(false) }

    IconButton(onClick = { isOpen = true }) {
        Icon(
            imageVector = Icons.Filled.MoreHoriz,
            contentDescription = stringResource(R.string.compose_more),
        )
    }

    DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
        OverflowMenuItems(
            canSchedule = canSchedule,
            hasTemplates = hasTemplates,
            signing = signing,
            onToggleSigning = onToggleSigning,
            onTemplates = onTemplates,
            onSendLater = onSendLater,
            onDiscard = onDiscard,
            onClose = { isOpen = false },
        )
    }
}

/**
 * The overflow menu's rows, apart from the menu so a screenshot test can draw them.
 *
 * Every row has the same shape: an icon in the leading slot, then the label in the menu's own
 * style. Discarding, the one row that loses work, sits below a divider. The writing help is not
 * here but in the bar, where it is seen.
 */
@Composable
internal fun ColumnScope.OverflowMenuItems(
    canSchedule: Boolean,
    hasTemplates: Boolean,
    signing: EncryptionPlan?,
    onToggleSigning: () -> Unit,
    onTemplates: () -> Unit,
    onSendLater: () -> Unit,
    onDiscard: () -> Unit,
    onClose: () -> Unit,
) {
    if (hasTemplates) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.template_insert)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Article, contentDescription = null) },
            onClick = {
                onClose()
                onTemplates()
            },
        )
    }

    if (canSchedule) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.compose_send_later)) },
            leadingIcon = { Icon(Icons.Outlined.Schedule, contentDescription = null) },
            onClick = {
                onClose()
                onSendLater()
            },
        )
    }

    if (signing != null) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.compose_sign)) },
            leadingIcon = { Icon(Icons.Outlined.Draw, contentDescription = null) },
            trailingIcon = {
                if (signing.sign) Icon(Icons.Filled.Check, contentDescription = null)
            },
            // Encrypted mail is signed inside, always.
            enabled = !signing.encrypt,
            onClick = {
                onClose()
                onToggleSigning()
            },
            modifier =
                Modifier.semantics {
                    role = Role.Checkbox
                    toggleableState = ToggleableState(signing.sign)
                },
        )
    }

    if (hasTemplates || canSchedule || signing != null) {
        HorizontalDivider(modifier = Modifier.padding(vertical = PlMailTheme.spacing.tiny))
    }

    DropdownMenuItem(
        text = { Text(stringResource(R.string.compose_discard)) },
        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
        onClick = {
            onClose()
            onDiscard()
        },
    )
}

/**
 * Bold, italic, underline, a bullet list and a quote.
 *
 * Deliberately five controls rather than a full toolbar. These are the ones people actually reach
 * for on a phone, and every additional one is another HTML construct the editor has to serialise
 * correctly into a message that has to render in someone else's client.
 *
 * **Pinned above the keyboard rather than drawn over the message**, and that is a correction. It
 * sat inside the scroller directly above the editor, which is the one place it cannot be: Android's
 * selection toolbar — Cut, Copy, Paste — is a floating window that appears *at the selection*, so
 * selecting a word in order to embolden it covered these controls with that. The reported result
 * was cutting the word instead, which is what the layout invited rather than a slip. Against the
 * keys the two can never want the same pixels.
 */
@Composable
private fun Formatting(
    state: com.mohamedrejeb.richeditor.model.RichTextState,
    onTemplates: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PlMailTheme.spacing.small),
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.tiny),
    ) {
        IconButton(onClick = { state.toggleSpanStyle(BOLD) }) {
            Icon(Icons.Filled.FormatBold, stringResource(R.string.compose_bold))
        }

        IconButton(onClick = { state.toggleSpanStyle(ITALIC) }) {
            Icon(Icons.Filled.FormatItalic, stringResource(R.string.compose_italic))
        }

        IconButton(onClick = { state.toggleSpanStyle(UNDERLINE) }) {
            Icon(Icons.Filled.FormatUnderlined, stringResource(R.string.compose_underline))
        }

        IconButton(onClick = { state.toggleUnorderedList() }) {
            Icon(
                Icons.AutoMirrored.Filled.FormatListBulleted,
                stringResource(R.string.compose_bullets),
            )
        }

        // Beside the lists, as on the web (#292): the chosen lines, or the one the cursor is in,
        // set off with a bar; pressed again inside a quote, the bar comes off.
        IconButton(
            onClick = {
                if (WriterQuotes.isQuoted(state)) {
                    state.removeParagraphStyle(WriterQuotes.QuoteStyle)
                } else {
                    state.addParagraphStyle(WriterQuotes.QuoteStyle)
                }
            }
        ) {
            Icon(Icons.Filled.FormatQuote, stringResource(R.string.compose_quote))
        }

        // Beside the formatting, where the caret is: a template goes in there.
        onTemplates?.let {
            IconButton(onClick = it) {
                Icon(Icons.AutoMirrored.Outlined.Article, stringResource(R.string.template_insert))
            }
        }
    }
}

@Composable
private fun composeStrings(): ComposeStrings =
    ComposeStrings(
        attributionFormat = stringResource(R.string.compose_attribution),
        forwardLabels =
            DraftComposer.ForwardLabels(
                heading = stringResource(R.string.compose_forwarded_heading),
                from = stringResource(R.string.compose_from_label),
                date = stringResource(R.string.compose_date_label),
                subject = stringResource(R.string.compose_subject_label),
                to = stringResource(R.string.compose_to_label),
                cc = stringResource(R.string.compose_cc_label),
            ),
    )

@Composable
private fun ComposeError.text(): String =
    when (this) {
        ComposeError.NoRecipients -> stringResource(R.string.compose_error_no_recipients)
        is ComposeError.DraftOnly -> stringResource(R.string.compose_error_draft_only, mailbox)
        is ComposeError.NotAnAddress -> stringResource(R.string.compose_error_not_an_address, text)
        ComposeError.NoIdentity -> stringResource(R.string.compose_error_no_identity)
        ComposeError.OriginalUnavailable -> stringResource(R.string.compose_error_no_original)
        is ComposeError.SaveFailed -> stringResource(R.string.compose_error_save_failed, message)
        is ComposeError.CancelFailed ->
            stringResource(R.string.compose_error_cancel_failed, message)
        is ComposeError.PolicyFailed ->
            stringResource(R.string.compose_crypto_policy_failed, message)
        ComposeError.AlreadySent -> stringResource(R.string.compose_error_already_sent)
        // Named, every one of them. A share that quietly arrives one file short
        // is the failure this whole path exists to make impossible, and a count
        // would leave the user working out which of four photos is missing.
        is ComposeError.AttachmentsTooLarge ->
            stringResource(R.string.compose_error_attachments_too_large, names.named(), limitMb)
        is ComposeError.AttachmentsUnreadable ->
            stringResource(R.string.compose_error_attachments_unreadable, names.named())
        is ComposeError.EncryptionBlocked -> block.text()
        ComposeError.KeysUnchecked -> stringResource(R.string.compose_crypto_unchecked)
        ComposeError.OriginalNotDecrypted ->
            stringResource(R.string.compose_crypto_original_not_decrypted)
        ComposeError.SealedOnWeb -> stringResource(R.string.compose_crypto_sealed_on_web)
        ComposeError.DraftNotDecrypted ->
            stringResource(R.string.compose_crypto_draft_not_decrypted)
        is ComposeError.TemplateFailed -> stringResource(R.string.template_failed, message)
        ComposeError.NothingToSaveAsTemplate -> stringResource(R.string.template_nothing_to_save)
        is ComposeError.AttachFromFailed ->
            stringResource(R.string.attach_from_failed, reasons.distinct().joinToString(" "))
    }

/**
 * File names as one run of text.
 *
 * A plain comma, deliberately not a localised list conjunction: these are file names, and "and"
 * between two of them reads as part of the second name often enough to matter.
 */
private fun List<String>.named(): String = joinToString(", ")

/**
 * A field with no box around it.
 *
 * The composer is a document, not a form: an outlined box per line turns "write a message" into
 * "fill this in". The separation comes from the hairlines between rows instead, and the focus
 * indicator is the cursor plus the accent underline Material draws anyway.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun flatFieldColors() =
    TextFieldDefaults.colors(
        focusedContainerColor = PlMailTheme.colors.surface,
        unfocusedContainerColor = PlMailTheme.colors.surface,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
        cursorColor = PlMailTheme.colors.accent,
        focusedPlaceholderColor = PlMailTheme.colors.fieldPlaceholder,
        unfocusedPlaceholderColor = PlMailTheme.colors.fieldPlaceholder,
    )

private suspend fun SnackbarHostState.showMessage(message: String) {
    // The previous one is dropped rather than queued: a stack of stale errors
    // behind a fresh one is noise, and only the newest is actionable.
    currentSnackbarData?.dismiss()
    showSnackbar(message)
}

/** Enough of the quote to recognise it, without a second HTML renderer on this screen. */
internal fun String.strippedOfTags(): String =
    replace(Regex("<br\\s*/?>|</p>|</div>|</blockquote>"), "\n")
        .replace(Regex("<[^>]*>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .lines()
        .joinToString("\n") { it.trim() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

private val BOLD =
    androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)

private val ITALIC =
    androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)

private val UNDERLINE =
    androidx.compose.ui.text.SpanStyle(
        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline
    )

/**
 * Draws the images in the text (#153): each `cid:` the editor holds, found among the draft's images
 * by Content-ID — the picked file while this phone has it, the part on the server otherwise.
 */
@OptIn(ExperimentalRichTextApi::class)
private class DraftImageLoader(
    private val accountKey: String,
    private val attachments: List<StagedAttachment>,
) : ImageLoader {
    @Composable
    override fun load(model: Any): ImageData? {
        val cid = (model as? String)?.removePrefix("cid:") ?: return null
        val image = attachments.firstOrNull { it.cid == cid } ?: return null
        val source =
            image.uri
                ?: image.blobId?.let { DraftImageUri.of(accountKey, it, image.originalType) }
                ?: return null

        return ImageData(
            painter = rememberAsyncImagePainter(source),
            contentDescription = image.originalName,
        )
    }
}
