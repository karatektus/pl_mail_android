package de.plmail.feature.compose.templates

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohamedrejeb.richeditor.model.RichTextState
import com.mohamedrejeb.richeditor.model.rememberRichTextState
import com.mohamedrejeb.richeditor.ui.material3.RichTextEditor
import com.mohamedrejeb.richeditor.ui.material3.RichTextEditorDefaults
import de.plmail.core.data.TemplateLibrary
import de.plmail.core.data.TemplateNode
import de.plmail.core.data.TemplatePlace
import de.plmail.core.designsystem.PlMailEmptyState
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.feature.compose.R
import de.plmail.jmap.methods.Template
import de.plmail.jmap.methods.TemplateFolder
import de.plmail.jmap.protocol.TemplatesCapability

/**
 * Settings → Templates (#116): the same tree the web draws — the top level, then one node per mail
 * account — with folders inside, and an editor whose variables are chips.
 *
 * The editor offers exactly the variables the server lists in its capability; anything else in
 * braces would be stored as text and sent as written.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatesScreen(onBack: () -> Unit, viewModel: TemplatesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbars = remember { SnackbarHostState() }

    LaunchedEffect(state.problem) {
        val problem = state.problem ?: return@LaunchedEffect

        snackbars.showSnackbar(problem)
        viewModel.problemShown()
    }

    val editing = state.editing
    val library = state.library

    if (editing != null && library != null) {
        TemplateEditor(
            draft = editing,
            library = library,
            isSaving = state.isSaving,
            snackbars = snackbars,
            onClose = viewModel::close,
            onSave = viewModel::save,
            onDuplicate = viewModel::duplicate,
            onDelete = viewModel::delete,
        )
    } else {
        TemplateTree(
            state = state,
            snackbars = snackbars,
            onBack = onBack,
            onRetry = viewModel::refresh,
            onOpen = viewModel::open,
            onCreate = viewModel::create,
            onDuplicate = viewModel::duplicate,
            onDelete = viewModel::delete,
            onCreateFolder = viewModel::createFolder,
            onRenameFolder = viewModel::renameFolder,
            onDeleteFolder = viewModel::deleteFolder,
        )
    }
}

/** A dialog the tree has open. Held as state so a rotation keeps it. */
private sealed interface TreeDialog {
    data class NewFolder(val place: TemplatePlace) : TreeDialog

    data class RenameFolder(val folder: TemplateFolder) : TreeDialog

    data class DeleteFolder(val folder: TemplateFolder) : TreeDialog

    data class DeleteTemplate(val template: Template) : TreeDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemplateTree(
    state: TemplatesUiState,
    snackbars: SnackbarHostState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (Template) -> Unit,
    onCreate: (TemplatePlace) -> Unit,
    onDuplicate: (Template, String) -> Unit,
    onDelete: (String) -> Unit,
    onCreateFolder: (String, TemplatePlace) -> Unit,
    onRenameFolder: (String, String) -> Unit,
    onDeleteFolder: (String) -> Unit,
) {
    val theme = PlMailTheme.values
    val labels = templateLabels()
    var dialog by remember { mutableStateOf<TreeDialog?>(null) }
    val topLevel = TemplatePlace(accountId = null, folderId = null, depth = 0)
    val copyOf = stringResource(R.string.templates_copy_of, "%s")
    // A folder the user made keeps the list, empty or not: it would otherwise
    // vanish the moment it was created.
    val isEmpty = state.library?.let { it.templates.isEmpty() && it.folders.isEmpty() } == true

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = theme.colors.surface,
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                colors = barColors(),
                title = { Text(stringResource(R.string.templates_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.compose_back),
                        )
                    }
                },
                actions = {
                    if (state.library != null) {
                        IconButton(onClick = { dialog = TreeDialog.NewFolder(topLevel) }) {
                            Icon(
                                Icons.Outlined.CreateNewFolder,
                                stringResource(R.string.templates_new_folder),
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (state.library != null && !isEmpty) {
                val label = stringResource(R.string.templates_new)

                // Labelled on the button itself: its text did not reach the
                // accessibility tree, and a button that reads as nothing is a
                // button TalkBack users cannot find.
                ExtendedFloatingActionButton(
                    onClick = { onCreate(topLevel) },
                    modifier = Modifier.semantics { contentDescription = label },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.templates_new)) },
                )
            }
        },
    ) { insets ->
        val library = state.library

        Box(modifier = Modifier.fillMaxSize().padding(insets)) {
            when {
                library == null && state.isLoading ->
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                library == null ->
                    Column(
                        modifier = Modifier.padding(theme.spacing.gutter),
                        verticalArrangement = Arrangement.spacedBy(theme.spacing.small),
                    ) {
                        Text(
                            stringResource(R.string.template_load_failed),
                            color = theme.colors.inkMuted,
                        )
                        TextButton(onClick = onRetry) {
                            Text(stringResource(R.string.templates_retry))
                        }
                    }
                isEmpty ->
                    PlMailEmptyState(
                        icon = Icons.AutoMirrored.Outlined.Article,
                        title = stringResource(R.string.templates_empty_title),
                        body = stringResource(R.string.templates_empty),
                        action = {
                            Button(onClick = { onCreate(topLevel) }) {
                                Text(stringResource(R.string.templates_new))
                            }
                        },
                    )
                else ->
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(
                            items = flatten(library.tree()).filter { it.isWorthARow },
                            key = { it.key },
                        ) { row ->
                            TreeRow(
                                row = row,
                                labels = labels,
                                onOpen = onOpen,
                                onCreate = onCreate,
                                onNewFolder = { dialog = TreeDialog.NewFolder(it) },
                                onRenameFolder = { dialog = TreeDialog.RenameFolder(it) },
                                onDeleteFolder = { dialog = TreeDialog.DeleteFolder(it) },
                                onDuplicate = { onDuplicate(it, copyOf.format(it.name)) },
                                onDelete = { dialog = TreeDialog.DeleteTemplate(it) },
                            )
                        }

                        // Room for the button over the last row.
                        item { Box(Modifier.heightIn(min = 96.dp)) }
                    }
            }
        }
    }

    when (val open = dialog) {
        null -> Unit
        is TreeDialog.NewFolder ->
            NameDialog(
                title = stringResource(R.string.templates_new_folder),
                initial = "",
                onDone = { name ->
                    onCreateFolder(name, open.place)
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
        is TreeDialog.RenameFolder ->
            NameDialog(
                title = stringResource(R.string.templates_rename),
                initial = open.folder.name,
                onDone = { name ->
                    onRenameFolder(open.folder.id, name)
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
        is TreeDialog.DeleteFolder ->
            ConfirmDialog(
                title = stringResource(R.string.templates_delete_folder_title, open.folder.name),
                text = stringResource(R.string.templates_delete_folder_text),
                onConfirm = {
                    onDeleteFolder(open.folder.id)
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
        is TreeDialog.DeleteTemplate ->
            ConfirmDialog(
                title = stringResource(R.string.templates_delete_title, open.template.name),
                text = stringResource(R.string.templates_delete_text),
                onConfirm = {
                    onDelete(open.template.id)
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
    }
}

/** One row of the tree, with how far in it sits. */
private data class TreeLine(val node: TemplateNode, val depth: Int) {
    val key: String
        get() =
            when (node) {
                is TemplateNode.Account -> "a:${node.account.accountId}"
                is TemplateNode.Folder -> "f:${node.folder.id}"
                is TemplateNode.Leaf -> "t:${node.template.id}"
            }

    /** An account nothing is filed under is not a folder anybody made (#209). */
    val isWorthARow: Boolean
        get() = (node as? TemplateNode.Account)?.children?.isNotEmpty() != false
}

private fun flatten(nodes: List<TemplateNode>, depth: Int = 0): List<TreeLine> =
    nodes.flatMap { node ->
        listOf(TreeLine(node, depth)) +
            when (node) {
                is TemplateNode.Account -> flatten(node.children, depth + 1)
                is TemplateNode.Folder -> flatten(node.children, depth + 1)
                is TemplateNode.Leaf -> emptyList()
            }
    }

@Composable
private fun TreeRow(
    row: TreeLine,
    labels: TemplateLabels,
    onOpen: (Template) -> Unit,
    onCreate: (TemplatePlace) -> Unit,
    onNewFolder: (TemplatePlace) -> Unit,
    onRenameFolder: (TemplateFolder) -> Unit,
    onDeleteFolder: (TemplateFolder) -> Unit,
    onDuplicate: (Template) -> Unit,
    onDelete: (Template) -> Unit,
) {
    val theme = PlMailTheme.values
    var isMenuOpen by remember { mutableStateOf(false) }
    val node = row.node
    val place =
        when (node) {
            is TemplateNode.Account -> TemplatePlace(node.account.accountId, null, row.depth)
            is TemplateNode.Folder ->
                TemplatePlace(node.folder.accountId, node.folder.id, row.depth)
            is TemplateNode.Leaf -> null
        }

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .then(
                    if (node is TemplateNode.Leaf) Modifier.clickable { onOpen(node.template) }
                    else Modifier
                )
                .heightIn(min = theme.spacing.touchTarget)
                .padding(
                    start = theme.spacing.gutter + 24.dp * row.depth,
                    end = theme.spacing.tiny,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
    ) {
        Icon(
            imageVector =
                when (node) {
                    is TemplateNode.Account -> Icons.Outlined.AccountCircle
                    is TemplateNode.Folder -> Icons.Outlined.Folder
                    is TemplateNode.Leaf -> Icons.AutoMirrored.Outlined.Article
                },
            contentDescription = null,
            tint = if (node is TemplateNode.Leaf) theme.colors.inkSoft else theme.colors.inkMuted,
            modifier = if (node is TemplateNode.Leaf) Modifier else Modifier.size(18.dp),
        )

        Column(modifier = Modifier.weight(1f).padding(vertical = theme.spacing.small)) {
            Text(
                text =
                    when (node) {
                        is TemplateNode.Account -> node.account.name
                        is TemplateNode.Folder -> node.folder.name
                        is TemplateNode.Leaf -> node.template.name
                    },
                // A heading over what is filed there, not one more row to open.
                style =
                    if (node is TemplateNode.Leaf) MaterialTheme.typography.bodyLarge
                    else MaterialTheme.typography.labelLarge,
                color = if (node is TemplateNode.Leaf) theme.colors.ink else theme.colors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (node is TemplateNode.Leaf) {
                Text(
                    text = labels.preview(node.template.htmlBody),
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Box {
            IconButton(onClick = { isMenuOpen = true }) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.templates_more))
            }

            DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                val close = { isMenuOpen = false }

                when (node) {
                    is TemplateNode.Leaf -> {
                        MenuEntry(stringResource(R.string.templates_duplicate), close) {
                            onDuplicate(node.template)
                        }
                        MenuEntry(stringResource(R.string.templates_delete), close) {
                            onDelete(node.template)
                        }
                    }
                    else -> {
                        MenuEntry(stringResource(R.string.templates_new_here), close) {
                            place?.let(onCreate)
                        }
                        MenuEntry(stringResource(R.string.templates_folder_here), close) {
                            place?.let(onNewFolder)
                        }

                        if (node is TemplateNode.Folder) {
                            MenuEntry(stringResource(R.string.templates_rename), close) {
                                onRenameFolder(node.folder)
                            }
                            MenuEntry(stringResource(R.string.templates_delete), close) {
                                onDeleteFolder(node.folder)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A row of a tree row's menu: closes the menu, then acts. */
@Composable
private fun MenuEntry(text: String, close: () -> Unit, action: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        onClick = {
            close()
            action()
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemplateEditor(
    draft: TemplateDraft,
    library: TemplateLibrary,
    isSaving: Boolean,
    snackbars: SnackbarHostState,
    onClose: () -> Unit,
    onSave: (String, String, String, TemplatePlace) -> Unit,
    onDuplicate: (Template, String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val theme = PlMailTheme.values
    val labels = templateLabels()
    val capability = library.capability
    val known = remember(capability) { capability.variables.map { it.name }.toSet() }
    val body = rememberRichTextState()
    var name by rememberSaveable(draft.serial) { mutableStateOf(draft.name) }
    var subject by rememberSaveable(draft.serial) { mutableStateOf(draft.subject) }
    var place by remember(draft.serial) { mutableStateOf(draft.place) }
    var loadedHtml by remember(draft.serial) { mutableStateOf<String?>(null) }
    var isMenuOpen by remember { mutableStateOf(false) }
    var isAskingDiscard by remember { mutableStateOf(false) }
    var isAskingDelete by remember { mutableStateOf(false) }
    val copyOf = stringResource(R.string.templates_copy_of, "%s")

    LaunchedEffect(draft.serial) {
        body.setHtml(TemplateMarkup.storedToEditor(draft.htmlBody, known, labels::of))
        loadedHtml = body.toHtml()
    }

    val isChanged =
        name != draft.name ||
            subject != draft.subject ||
            place != draft.place ||
            (loadedHtml != null && body.toHtml() != loadedHtml)

    fun leave() {
        if (isChanged) isAskingDiscard = true else onClose()
    }

    BackHandler(onBack = ::leave)

    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        containerColor = theme.colors.surface,
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                colors = barColors(),
                title = {
                    Text(
                        stringResource(
                            if (draft.id == null) R.string.templates_new
                            else R.string.templates_edit
                        )
                    )
                },
                navigationIcon = {
                    IconButton(onClick = ::leave) {
                        Icon(Icons.Filled.Close, stringResource(R.string.compose_back))
                    }
                },
                actions = {
                    TextButton(
                        enabled = name.isNotBlank() && !isSaving,
                        onClick = {
                            onSave(
                                name,
                                subject,
                                TemplateMarkup.editorToStored(body.toHtml()),
                                place,
                            )
                        },
                    ) {
                        Text(stringResource(R.string.templates_save))
                    }

                    val id = draft.id

                    if (id != null) {
                        Box {
                            IconButton(onClick = { isMenuOpen = true }) {
                                Icon(Icons.Filled.MoreVert, stringResource(R.string.templates_more))
                            }

                            DropdownMenu(
                                expanded = isMenuOpen,
                                onDismissRequest = { isMenuOpen = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.templates_duplicate)) },
                                    onClick = {
                                        isMenuOpen = false
                                        val template =
                                            library.templates.firstOrNull { it.id == id }
                                                ?: return@DropdownMenuItem
                                        onDuplicate(template, copyOf.format(template.name))
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.templates_delete)) },
                                    onClick = {
                                        isMenuOpen = false
                                        isAskingDelete = true
                                    },
                                )
                            }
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
                    .padding(horizontal = theme.spacing.gutter),
            verticalArrangement = Arrangement.spacedBy(theme.spacing.medium),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(capability.maxNameLength) },
                label = { Text(stringResource(R.string.templates_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            PlaceField(
                places = library.placements(),
                selected = place,
                topLevel = stringResource(R.string.templates_top_level),
                onSelect = { place = it },
            )

            OutlinedTextField(
                value = subject,
                onValueChange = { subject = it },
                label = { Text(stringResource(R.string.templates_subject)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            EditorBar(
                state = body,
                capability = capability,
                labels = labels,
            )

            RichTextEditor(
                state = body,
                placeholder = { Text(stringResource(R.string.templates_body_hint)) },
                colors =
                    RichTextEditorDefaults.richTextEditorColors(
                        containerColor = theme.colors.surface,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        cursorColor = theme.colors.accent,
                        placeholderColor = theme.colors.fieldPlaceholder,
                        textColor = theme.colors.ink,
                    ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
            )
        }
    }

    if (isAskingDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.templates_discard_title),
            text = null,
            confirm = stringResource(R.string.templates_discard),
            onConfirm = {
                isAskingDiscard = false
                onClose()
            },
            onDismiss = { isAskingDiscard = false },
        )
    }

    if (isAskingDelete) {
        ConfirmDialog(
            title = stringResource(R.string.templates_delete_title, draft.name),
            text = stringResource(R.string.templates_delete_text),
            onConfirm = {
                isAskingDelete = false
                draft.id?.let(onDelete)
            },
            onDismiss = { isAskingDelete = false },
        )
    }
}

/** Where the template is filed: the top level, an account, or a folder, indented as in the tree. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaceField(
    places: List<TemplatePlace>,
    selected: TemplatePlace,
    topLevel: String,
    onSelect: (TemplatePlace) -> Unit,
) {
    var isOpen by remember { mutableStateOf(false) }

    fun TemplatePlace.same(other: TemplatePlace) =
        folderId == other.folderId && (folderId != null || accountId == other.accountId)

    fun TemplatePlace.words() = name ?: topLevel

    ExposedDropdownMenuBox(expanded = isOpen, onExpandedChange = { isOpen = it }) {
        OutlinedTextField(
            value = (places.firstOrNull { it.same(selected) } ?: selected).words(),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.templates_place)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isOpen) },
            modifier =
                Modifier.fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )

        ExposedDropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            places.forEach { place ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = place.words(),
                            fontWeight = if (place.folderId == null) FontWeight.SemiBold else null,
                            modifier = Modifier.padding(start = 16.dp * place.depth),
                        )
                    },
                    onClick = {
                        onSelect(place)
                        isOpen = false
                    },
                )
            }
        }
    }
}

/** Formatting, and Insert variable with the server's own list of them. */
@Composable
private fun EditorBar(
    state: RichTextState,
    capability: TemplatesCapability,
    labels: TemplateLabels,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    var isAskingDate by remember { mutableStateOf(false) }

    fun insert(token: String) {
        state.insertHtmlAfterSelection(
            "<p>" + TemplateMarkup.chipFor(token, labels.of(token)) + "</p>"
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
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

        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            TextButton(onClick = { isMenuOpen = true }) {
                Icon(Icons.Outlined.DataObject, contentDescription = null)
                Text(
                    stringResource(R.string.templates_insert_variable),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }

            DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                capability.variables.forEach { variable ->
                    DropdownMenuItem(
                        text = { Text(labels.name(variable.name)) },
                        onClick = {
                            isMenuOpen = false
                            if (variable.name == "date") isAskingDate = true
                            else insert(variable.name)
                        },
                    )
                }
            }
        }
    }

    if (isAskingDate) {
        DateDialog(
            capability = capability,
            labels = labels,
            onInsert = { token ->
                isAskingDate = false
                insert(token)
            },
            onDismiss = { isAskingDate = false },
        )
    }
}

/**
 * A date variable's two settings: how far from the day the template is used, and how it is written.
 * The answer is the stored token, `date|offset=+7d|format=long`.
 *
 * The offset is a stepper, not a text field, and not only because a count of days is a thumb's job:
 * a field here takes the keyboard from the template's editor, and the editor, given the keyboard
 * back, replays its own text over the chip that was just inserted.
 */
@Composable
private fun DateDialog(
    capability: TemplatesCapability,
    labels: TemplateLabels,
    onInsert: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = PlMailTheme.values
    var offset by rememberSaveable { mutableIntStateOf(0) }
    var unit by rememberSaveable { mutableStateOf(capability.dateOffsetUnits.first()) }
    var format by rememberSaveable {
        mutableStateOf(
            capability.dateFormats.firstOrNull { it == "long" } ?: capability.dateFormats.first()
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.template_var_date)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
                Text(
                    stringResource(R.string.templates_date_offset),
                    style = MaterialTheme.typography.labelLarge,
                    color = theme.colors.inkSoft,
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        enabled = offset > -MAX_OFFSET,
                        onClick = { offset -= 1 },
                    ) {
                        Icon(Icons.Filled.Remove, stringResource(R.string.templates_date_earlier))
                    }
                    Text(
                        text = if (offset > 0) "+$offset" else offset.toString(),
                        style = MaterialTheme.typography.titleMedium,
                        color = theme.colors.ink,
                        modifier = Modifier.widthIn(min = 48.dp),
                        textAlign = TextAlign.Center,
                    )
                    IconButton(
                        enabled = offset < MAX_OFFSET,
                        onClick = { offset += 1 },
                    ) {
                        Icon(Icons.Filled.Add, stringResource(R.string.templates_date_later))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
                    capability.dateOffsetUnits.forEach { option ->
                        FilterChip(
                            selected = unit == option,
                            onClick = { unit = option },
                            label = { Text(unitName(option)) },
                        )
                    }
                }

                Text(
                    stringResource(R.string.templates_date_format),
                    style = MaterialTheme.typography.labelLarge,
                    color = theme.colors.inkSoft,
                )

                capability.dateFormats.forEach { option ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { format = option },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = format == option, onClick = { format = option })
                        Text(labels.dateFormat(option))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val days = offset
                    val parts =
                        listOfNotNull(
                            "date",
                            if (days == 0) null
                            else "offset=" + (if (days > 0) "+" else "") + days + unit,
                            "format=$format",
                        )
                    onInsert(parts.joinToString("|"))
                }
            ) {
                Text(stringResource(R.string.templates_insert))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.templates_cancel)) }
        },
    )
}

private const val MAX_OFFSET = 99

@Composable
private fun unitName(unit: String): String =
    when (unit) {
        "d" -> stringResource(R.string.templates_date_days)
        "w" -> stringResource(R.string.templates_date_weeks)
        "m" -> stringResource(R.string.templates_date_months)
        else -> unit
    }

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Selected whole, so a rename starts by replacing the old name and an
    // edit to it is one tap away — not typed in front of it.
    var name by remember {
        mutableStateOf(TextFieldValue(initial, selection = TextRange(0, initial.length)))
    }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.templates_folder_name)) },
                singleLine = true,
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(enabled = name.text.isNotBlank(), onClick = { onDone(name.text) }) {
                Text(stringResource(R.string.templates_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.templates_cancel)) }
        },
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirm: String = stringResource(R.string.templates_delete),
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = text?.let { { Text(it) } },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.templates_cancel)) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun barColors() =
    TopAppBarDefaults.topAppBarColors(
        containerColor = PlMailTheme.colors.surface,
        scrolledContainerColor = PlMailTheme.colors.surface,
        titleContentColor = PlMailTheme.colors.ink,
        navigationIconContentColor = PlMailTheme.colors.inkSoft,
        actionIconContentColor = PlMailTheme.colors.inkSoft,
    )

private val BOLD = androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)
private val ITALIC =
    androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
private val UNDERLINE =
    androidx.compose.ui.text.SpanStyle(
        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline
    )
