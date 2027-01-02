package de.plmail.feature.compose

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import de.plmail.core.data.IntegrationThumbnailUri
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.methods.Integration
import de.plmail.jmap.methods.IntegrationEntry
import de.plmail.jmap.methods.TimelineBucket
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Where to attach from (#176): this phone's files, or one of the connections the web composer's
 * picker offers. Opened from the attach button only when there is a connection to offer.
 */
@Composable
internal fun AttachSourceMenu(
    isOpen: Boolean,
    sources: List<Integration>,
    onDismiss: () -> Unit,
    onPhone: () -> Unit,
    onSource: (Integration) -> Unit,
) {
    DropdownMenu(expanded = isOpen, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.attach_from_phone)) },
            leadingIcon = { Icon(Icons.Outlined.PhoneAndroid, contentDescription = null) },
            onClick = onPhone,
        )

        sources.forEach { source ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.attach_from, source.name)) },
                leadingIcon = { Icon(Icons.Outlined.Cloud, contentDescription = null) },
                onClick = { onSource(source) },
            )
        }
    }
}

/**
 * One connection, folder by folder (#176): folders open, files are ticked, and Attach has the
 * server fetch every ticked file into this message — the phone downloads none of them. Ticks
 * survive moving between folders, so files from two places go in one attach.
 *
 * Since #182 it is also what the web's picker is (pl_mail#943). A file shows its preview where the
 * service has them, a search field is there where the service can search, and its sideways jumps (a
 * photo library's Albums and People) are chips under it. A photo library is drawn as the web draws
 * it, which is how Immich draws itself: a dense grid of photos under the day they were taken, no
 * file names, a check on what is chosen, people as round portraits, and a date bar down the right
 * that opens the library at any month. On a server from before #943 none of that is offered and the
 * sheet is the list of names it was.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AttachFromSheet(
    picker: AttachPicker,
    onOpenFolder: (IntegrationEntry) -> Unit,
    onUp: () -> Unit,
    onToggle: (IntegrationEntry) -> Unit,
    onLoadMore: () -> Unit,
    onAttach: () -> Unit,
    onDismiss: () -> Unit,
    onShortcut: (IntegrationEntry?) -> Unit = {},
    onQuery: (String) -> Unit = {},
    onSearch: () -> Unit = {},
    onMonth: (TimelineBucket) -> Unit = {},
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val theme = PlMailTheme.values

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = theme.colors.surface,
    ) {
        AttachFromContent(
            picker = picker,
            onOpenFolder = onOpenFolder,
            onUp = onUp,
            onToggle = onToggle,
            onLoadMore = onLoadMore,
            onAttach = onAttach,
            onShortcut = onShortcut,
            onQuery = onQuery,
            onSearch = onSearch,
            onMonth = onMonth,
        )
    }
}

/** The sheet's inside, apart from the sheet so a screenshot test can draw it. */
@Composable
internal fun AttachFromContent(
    picker: AttachPicker,
    onOpenFolder: (IntegrationEntry) -> Unit,
    onUp: () -> Unit,
    onToggle: (IntegrationEntry) -> Unit,
    onLoadMore: () -> Unit,
    onAttach: () -> Unit,
    onShortcut: (IntegrationEntry?) -> Unit,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    onMonth: (TimelineBucket) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = PlMailTheme.values

    Column(
        modifier =
            modifier
                .navigationBarsPadding()
                .padding(bottom = theme.spacing.medium)
                // A photo grid wants the room a library deserves; a folder of five files does not.
                .then(if (picker.isPhotoGrid) Modifier.fillMaxHeight(0.92f) else Modifier)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = theme.spacing.small),
        ) {
            if (picker.canGoBack) {
                IconButton(onClick = onUp) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.attach_from_up),
                    )
                }
            }

            Text(
                text =
                    picker.searched?.let { stringResource(R.string.attach_from_searched, it) }
                        ?: picker.month?.let {
                            monthName(it, LocalConfiguration.current.locales[0])
                        }
                        ?: picker.path.lastOrNull()?.name
                        ?: picker.source.name,
                style = MaterialTheme.typography.titleMedium,
                color = theme.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier.weight(1f)
                        .padding(horizontal = theme.spacing.small, vertical = theme.spacing.small),
            )
        }

        if (picker.canSearch || picker.searched != null) {
            SearchField(picker = picker, onQuery = onQuery, onSearch = onSearch)
        }

        Shortcuts(picker = picker, onShortcut = onShortcut)

        Box(
            modifier =
                if (picker.isPhotoGrid) Modifier.weight(1f)
                else Modifier.heightIn(min = 160.dp, max = 460.dp)
        ) {
            when {
                picker.error != null && picker.entries.isEmpty() ->
                    Note(stringResource(R.string.attach_from_unreachable, picker.error))
                picker.isLoading && picker.entries.isEmpty() -> Spinner()
                picker.entries.isEmpty() && picker.nextCursor == null ->
                    Note(
                        picker.searched?.let { stringResource(R.string.attach_from_no_results, it) }
                            ?: stringResource(R.string.attach_from_empty)
                    )
                picker.entries.any { it.isPerson } ->
                    PeopleGrid(picker = picker, onOpen = onOpenFolder, onLoadMore = onLoadMore)
                picker.isPhotoGrid ->
                    Row {
                        PhotoGrid(
                            picker = picker,
                            onOpenFolder = onOpenFolder,
                            onToggle = onToggle,
                            onLoadMore = onLoadMore,
                            modifier = Modifier.weight(1f),
                        )

                        if (picker.buckets.isNotEmpty() && picker.searched == null) {
                            DateBar(
                                buckets = picker.buckets,
                                current = picker.month,
                                onMonth = onMonth,
                            )
                        }
                    }
                else -> FileList(picker, onOpenFolder, onToggle, onLoadMore)
            }
        }

        Row(
            horizontalArrangement = Arrangement.End,
            modifier =
                Modifier.fillMaxWidth()
                    .padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.small),
        ) {
            Button(
                onClick = onAttach,
                enabled = picker.chosen.isNotEmpty() && !picker.isAttaching,
            ) {
                if (picker.isAttaching) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier =
                            Modifier.padding(end = theme.spacing.small).heightIn(max = 18.dp),
                    )
                }

                Text(
                    if (picker.chosen.isEmpty()) stringResource(R.string.attach_from_attach)
                    else stringResource(R.string.attach_from_attach_count, picker.chosen.size)
                )
            }
        }
    }
}

/**
 * Immich's search pill: a rounded field with the magnifier in it. Submitted with the keyboard's
 * search key, as the web's form is with Enter: a photo search is a request to the service, not a
 * filter worth running on every letter.
 */
@Composable
private fun SearchField(picker: AttachPicker, onQuery: (String) -> Unit, onSearch: () -> Unit) {
    val theme = PlMailTheme.values
    val keyboard = LocalSoftwareKeyboardController.current

    TextField(
        value = picker.query,
        onValueChange = onQuery,
        singleLine = true,
        placeholder = {
            Text(
                when {
                    // In People the service filters faces by name rather than searching photos.
                    picker.path.lastOrNull()?.id == PEOPLE ->
                        stringResource(R.string.attach_from_search_people)
                    picker.source.isMediaLibrary ->
                        stringResource(R.string.attach_from_search_photos)
                    else -> stringResource(R.string.attach_from_search, picker.source.name)
                }
            )
        },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = {
            if (picker.query.isNotEmpty()) {
                IconButton(
                    onClick = {
                        onQuery("")
                        if (picker.searched != null) onSearch()
                    }
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.attach_from_search_clear),
                    )
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions =
            KeyboardActions(
                onSearch = {
                    onSearch()
                    keyboard?.hide()
                }
            ),
        shape = RoundedCornerShape(50),
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = theme.colors.sunken,
                unfocusedContainerColor = theme.colors.sunken,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.tiny),
    )
}

/**
 * The service's sideways jumps as chips. In a photo library the first is the library itself, which
 * is where the picker opens, so there is always a way back to all of it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Shortcuts(picker: AttachPicker, onShortcut: (IntegrationEntry?) -> Unit) {
    if (picker.shortcuts.isEmpty()) return

    val theme = PlMailTheme.values
    val here = picker.path.firstOrNull()?.id

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.small),
        contentPadding = PaddingValues(horizontal = theme.spacing.gutter),
        modifier = Modifier.fillMaxWidth().padding(vertical = theme.spacing.tiny),
    ) {
        if (picker.source.isMediaLibrary) {
            item(key = "library") {
                FilterChip(
                    selected = here == null && picker.searched == null,
                    onClick = { onShortcut(null) },
                    label = { Text(stringResource(R.string.attach_from_all_photos)) },
                    leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null, Modifier.size(18.dp)) },
                )
            }
        }

        items(items = picker.shortcuts, key = { it.id }) { shortcut ->
            FilterChip(
                selected = here == shortcut.id && picker.searched == null,
                onClick = { onShortcut(shortcut) },
                label = { Text(shortcut.name) },
            )
        }
    }
}

/**
 * The library as Immich shows it: photos edge to edge in square tiles, under the day they are from.
 * Albums, which a photo library lists beside its photos, keep their rows above the grid. Paging is
 * automatic, as scrolling a photo library is: the next page is asked for as the end comes into
 * view.
 */
@Composable
private fun PhotoGrid(
    picker: AttachPicker,
    onOpenFolder: (IntegrationEntry) -> Unit,
    onToggle: (IntegrationEntry) -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val grid = rememberLazyGridState()
    val locale = LocalConfiguration.current.locales[0]
    val folders = picker.entries.filter { it.isFolder }
    val photos = picker.entries.filter { !it.isFolder }
    // A search comes in the service's order of relevance, not by date: headings there gave each
    // photo a row of its own.
    val today = LocalToday.current
    val days =
        remember(picker.entries, picker.searched, locale, today) {
            if (picker.searched != null) listOf(null to photos) else byDay(photos, locale, today)
        }

    LaunchedEffect(grid, picker.nextCursor) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                if (picker.nextCursor != null && last >= grid.layoutInfo.totalItemsCount - 6) {
                    onLoadMore()
                }
            }
    }

    LazyVerticalGrid(
        state = grid,
        columns = GridCells.Adaptive(minSize = 80.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier.fillMaxHeight(),
    ) {
        gridItems(
            items = folders,
            key = { "folder:" + it.id },
            span = { GridItemSpan(maxLineSpan) },
        ) {
            EntryRow(entry = it, isChosen = false, thumbnail = null, onClick = { onOpenFolder(it) })
        }

        days.forEach { (day, photos) ->
            if (day != null) {
                item(key = "day:$day", span = { GridItemSpan(maxLineSpan) }) { DayHeader(day) }
            }

            gridItems(items = photos, key = { it.id }) { photo ->
                PhotoTile(
                    integrationId = picker.source.id,
                    photo = photo,
                    isChosen = photo.id in picker.chosen,
                    isChoosing = picker.chosen.isNotEmpty(),
                    onClick = { onToggle(photo) },
                )
            }
        }

        if (picker.nextCursor != null) {
            item(key = "more", span = { GridItemSpan(maxLineSpan) }) { Spinner() }
        }
    }
}

@Composable
private fun DayHeader(day: String) {
    val theme = PlMailTheme.values

    Text(
        text = day,
        style = MaterialTheme.typography.labelLarge,
        color = theme.colors.ink,
        modifier =
            Modifier.fillMaxWidth()
                .padding(
                    start = theme.spacing.gutter,
                    end = theme.spacing.gutter,
                    top = theme.spacing.medium,
                    bottom = theme.spacing.small,
                ),
    )
}

/**
 * One photo. A chosen one draws in from its edges with rounded corners and a filled check, as in
 * Immich, so a choice reads at a glance across a screenful; once anything is chosen the others show
 * an empty ring where the check would go. A video says so in its corner.
 */
@Composable
private fun PhotoTile(
    integrationId: String,
    photo: IntegrationEntry,
    isChosen: Boolean,
    isChoosing: Boolean,
    onClick: () -> Unit,
) {
    val theme = PlMailTheme.values
    val inset by animateDpAsState(if (isChosen) 10.dp else 0.dp, label = "inset")
    val corner by animateDpAsState(if (isChosen) 10.dp else 0.dp, label = "corner")

    Box(
        modifier =
            Modifier.aspectRatio(1f)
                .background(if (isChosen) theme.colors.accentSoft else theme.colors.surface)
                .toggleable(value = isChosen, role = Role.Checkbox, onValueChange = { onClick() })
                .semantics { contentDescription = photo.name }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier.fillMaxSize()
                    .padding(inset)
                    .clip(RoundedCornerShape(corner))
                    .background(theme.colors.sunken),
        ) {
            Icon(
                if (photo.type?.startsWith("video/") == true) Icons.Outlined.Movie
                else Icons.Outlined.Image,
                contentDescription = null,
                tint = theme.colors.inkFaint,
            )

            AsyncImage(
                model = IntegrationThumbnailUri.of(integrationId, photo.id),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (photo.type?.startsWith("video/") == true) {
            Icon(
                Icons.Filled.PlayCircle,
                contentDescription = stringResource(R.string.attach_from_video),
                tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp),
            )
        }

        if (isChosen) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = theme.colors.accent,
                modifier =
                    Modifier.align(Alignment.TopStart)
                        .padding(4.dp)
                        .size(22.dp)
                        .background(Color.White, CircleShape),
            )
        } else if (isChoosing) {
            Icon(
                Icons.Outlined.Circle,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).size(22.dp),
            )
        }
    }
}

/**
 * People as Immich lists them: round portraits with the name under each. Opening one lists them.
 */
@Composable
private fun PeopleGrid(
    picker: AttachPicker,
    onOpen: (IntegrationEntry) -> Unit,
    onLoadMore: () -> Unit,
) {
    val theme = PlMailTheme.values

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 96.dp),
        contentPadding = PaddingValues(theme.spacing.gutter),
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
        verticalArrangement = Arrangement.spacedBy(theme.spacing.medium),
        modifier = Modifier.fillMaxHeight(),
    ) {
        gridItems(items = picker.entries, key = { it.id }) { person ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { onOpen(person) },
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                        Modifier.fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(CircleShape)
                            .background(theme.colors.sunken),
                ) {
                    Icon(
                        Icons.Outlined.Person,
                        contentDescription = null,
                        tint = theme.colors.inkFaint,
                    )

                    if (picker.source.canThumbnail) {
                        AsyncImage(
                            model = IntegrationThumbnailUri.of(picker.source.id, person.id),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                Text(
                    text = person.name.ifBlank { stringResource(R.string.attach_from_unnamed) },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (person.name.isBlank()) theme.colors.inkFaint else theme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = theme.spacing.small),
                )
            }
        }

        if (picker.nextCursor != null) {
            item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onClick = onLoadMore) { Text(stringResource(R.string.attach_from_more)) }
            }
        }
    }
}

/**
 * The web's date bar (pl_mail#943): the library's months down the right edge, each as tall as its
 * share of the photos, so the bar has the shape of the library. Touch or drag it and the month
 * under the finger is named beside it; letting go opens the library there. A year is written where
 * it begins, unless it would land on the one before.
 */
@Composable
private fun DateBar(
    buckets: List<TimelineBucket>,
    current: TimelineBucket?,
    onMonth: (TimelineBucket) -> Unit,
) {
    val theme = PlMailTheme.values
    val total = buckets.sumOf { it.count }.coerceAtLeast(1)
    var pointed by remember { mutableStateOf<TimelineBucket?>(null) }
    val description = stringResource(R.string.attach_from_date_bar)

    BoxWithConstraints(
        modifier =
            Modifier.width(40.dp)
                .fillMaxHeight()
                .semantics { contentDescription = description }
                .pointerInput(buckets) {
                    fun at(y: Float): TimelineBucket {
                        val target = (y / size.height).coerceIn(0f, 1f) * total
                        var running = 0
                        return buckets.firstOrNull {
                            running += it.count
                            running >= target
                        } ?: buckets.last()
                    }

                    detectVerticalDragGestures(
                        onDragStart = { pointed = at(it.y) },
                        onVerticalDrag = { change, _ -> pointed = at(change.position.y) },
                        onDragEnd = {
                            pointed?.let(onMonth)
                            pointed = null
                        },
                        onDragCancel = { pointed = null },
                    )
                }
                .pointerInput(buckets) {
                    detectTapGestures { offset ->
                        val target = (offset.y / size.height).coerceIn(0f, 1f) * total
                        var running = 0
                        val month =
                            buckets.firstOrNull {
                                running += it.count
                                running >= target
                            } ?: buckets.last()
                        onMonth(month)
                    }
                }
    ) {
        val height = maxHeight
        var running = 0
        var lastYearAt = -100.dp

        buckets.forEachIndexed { index, bucket ->
            val top = height * (running.toFloat() / total)
            running += bucket.count

            if (bucket.label != buckets.getOrNull(index - 1)?.label && top - lastYearAt > 16.dp) {
                lastYearAt = top
                Text(
                    text = bucket.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.colors.inkMuted,
                    modifier = Modifier.offset(y = top).align(Alignment.TopCenter),
                )
            }

            if (bucket == current) {
                Box(
                    Modifier.offset(y = top)
                        .align(Alignment.TopEnd)
                        .padding(end = 2.dp)
                        .size(width = 4.dp, height = 12.dp)
                        .background(theme.colors.accent, RoundedCornerShape(2.dp))
                )
            }
        }

        pointed?.let { month ->
            val shown = buckets.takeWhile { it != month }.sumOf { it.count }
            Text(
                text = monthName(month, LocalConfiguration.current.locales[0]),
                style = MaterialTheme.typography.labelMedium,
                color = theme.colors.inverseInk,
                modifier =
                    Modifier.offset(x = (-120).dp, y = height * (shown.toFloat() / total))
                        .width(116.dp)
                        .background(theme.colors.inverseSurface, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/** Anything else: a list of names, with a preview in front of each file that has one. */
@Composable
private fun FileList(
    picker: AttachPicker,
    onOpenFolder: (IntegrationEntry) -> Unit,
    onToggle: (IntegrationEntry) -> Unit,
    onLoadMore: () -> Unit,
) {
    val theme = PlMailTheme.values

    LazyColumn {
        items(items = picker.entries, key = { it.id }) { entry ->
            EntryRow(
                entry = entry,
                isChosen = entry.id in picker.chosen,
                thumbnail =
                    if (picker.source.canThumbnail && !entry.isFolder)
                        IntegrationThumbnailUri.of(picker.source.id, entry.id)
                    else null,
                onClick = { if (entry.isFolder) onOpenFolder(entry) else onToggle(entry) },
            )
        }

        if (picker.nextCursor != null) {
            item(key = "more") {
                if (picker.isLoading) Spinner()
                else
                    TextButton(
                        onClick = onLoadMore,
                        modifier =
                            Modifier.fillMaxWidth().padding(horizontal = theme.spacing.gutter),
                    ) {
                        Text(stringResource(R.string.attach_from_more))
                    }
            }
        }
    }
}

/**
 * One file or folder. [thumbnail] is drawn over the file's icon, so a file whose preview does not
 * come — a zip, a service that has none for it — keeps the icon.
 */
@Composable
private fun EntryRow(
    entry: IntegrationEntry,
    isChosen: Boolean,
    thumbnail: String?,
    onClick: () -> Unit,
) {
    val theme = PlMailTheme.values

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
        modifier =
            Modifier.fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = theme.spacing.touchTarget)
                .padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.small),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier.size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        if (thumbnail != null) Modifier.background(theme.colors.sunken)
                        else Modifier
                    ),
        ) {
            Icon(
                imageVector =
                    when {
                        entry.isFolder -> Icons.Outlined.Folder
                        entry.type?.startsWith("image/") == true -> Icons.Outlined.Image
                        else -> Icons.AutoMirrored.Outlined.InsertDriveFile
                    },
                contentDescription = null,
                tint = theme.colors.inkMuted,
            )

            if (thumbnail != null) {
                AsyncImage(
                    model = thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyLarge,
                color = theme.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.MiddleEllipsis,
            )

            entry.size
                ?.takeIf { !entry.isFolder }
                ?.let { size ->
                    Text(
                        text = humanSize(size),
                        style = MaterialTheme.typography.labelMedium,
                        color = theme.colors.inkFaint,
                    )
                }
        }

        if (!entry.isFolder) {
            Checkbox(checked = isChosen, onCheckedChange = { onClick() })
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = PlMailTheme.colors.inkMuted,
        modifier = Modifier.fillMaxWidth().padding(PlMailTheme.spacing.gutter),
    )
}

@Composable
private fun Spinner() {
    Box(
        Modifier.fillMaxWidth().padding(PlMailTheme.spacing.large),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

/**
 * Today, for the day headings. A local so a screenshot can hold it still: its photos are from a
 * fixed year, and the year appears in their headings once it is no longer this one.
 */
internal val LocalToday = staticCompositionLocalOf<LocalDate> { LocalDate.now() }

/**
 * Photos under the day they are from, in the order the service gave them, as Immich heads them:
 * "Wed, 3 Dec", with the year once it is not this one. A photo with no date goes under no heading.
 */
internal fun byDay(
    photos: List<IntegrationEntry>,
    locale: Locale,
    today: LocalDate = LocalDate.now(),
): List<Pair<String?, List<IntegrationEntry>>> {
    val isKorean = locale.language == "ko"
    val thisYear =
        DateTimeFormatter.ofPattern(if (isKorean) "M월 d일 (EEE)" else "EEE, d MMM", locale)
    val otherYear =
        DateTimeFormatter.ofPattern(
            if (isKorean) "yyyy년 M월 d일 (EEE)" else "EEE, d MMM yyyy",
            locale,
        )
    val groups = mutableListOf<Pair<String?, MutableList<IntegrationEntry>>>()

    photos.forEach { photo ->
        val day =
            photo.modifiedAt
                ?.let { runCatching { OffsetDateTime.parse(it).toLocalDate() }.getOrNull() }
                ?.let { (if (it.year == today.year) thisYear else otherYear).format(it) }

        if (groups.lastOrNull()?.first == day && groups.isNotEmpty()) groups.last().second += photo
        else groups += day to mutableListOf(photo)
    }

    return groups
}

/** A photo library's list of people, whose search box filters names (pl_mail's Immich driver). */
private const val PEOPLE = "people"

/**
 * [bucket]'s month in the app's language, "Oktober 2019"; the server's English title on one from
 * before it sent the month itself.
 */
internal fun monthName(bucket: TimelineBucket, locale: Locale): String =
    bucket.month
        ?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        ?.let {
            val pattern = if (locale.language == "ko") "yyyy년 M월" else "LLLL yyyy"
            DateTimeFormatter.ofPattern(pattern, locale).format(it)
        } ?: bucket.title.ifBlank { bucket.label }

/** "820 KB", "1.4 MB": the size as the attachment list shows it. */
internal fun humanSize(bytes: Long): String =
    when {
        bytes < 1_000 -> "$bytes B"
        bytes < 1_000_000 -> "${(bytes + 500) / 1_000} KB"
        else -> "%.1f MB".format(java.util.Locale.ROOT, bytes / 1_000_000.0)
    }
