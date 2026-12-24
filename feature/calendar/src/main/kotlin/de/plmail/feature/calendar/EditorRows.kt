package de.plmail.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.plmail.core.database.CalendarEntity
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.calendar.EventColor

/**
 * One optional field of the editor: an icon, what it is, and what it is set to (#208).
 *
 * [onClick] null is a value this form cannot change, and then there is no arrow promising that it
 * can.
 */
@Composable
internal fun EditorRow(
    label: String,
    value: String,
    onClick: (() -> Unit)?,
    leading: @Composable () -> Unit,
) {
    val theme = PlMailTheme.values

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .then(
                    if (onClick == null) Modifier
                    else Modifier.clickable(onClickLabel = label, onClick = onClick)
                )
                .heightIn(min = ROW_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
    ) {
        Box(modifier = Modifier.size(ICON), contentAlignment = Alignment.Center) { leading() }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = theme.colors.inkMuted,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                color = theme.colors.ink,
            )
        }

        if (onClick != null) {
            Icon(
                imageVector = Icons.Filled.ArrowDropDown,
                contentDescription = null,
                tint = theme.colors.inkMuted,
            )
        }
    }
}

@Composable
internal fun RowIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = PlMailTheme.colors.inkMuted,
        modifier = Modifier.size(ICON),
    )
}

@Composable
internal fun ColorDot(color: Color) {
    Box(modifier = Modifier.size(DOT).background(color = color, shape = CircleShape))
}

/** Which calendar the event lands on. One: the server files an event in exactly one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarSheet(
    calendars: List<CalendarEntity>,
    /** The calendar the event is on already, listed whether it is hidden or not. */
    current: String?,
    selected: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = PlMailTheme.values
    // For this list only: ticking it puts no calendar back on the screen.
    var showsHidden by remember { mutableStateOf(false) }
    val listed = calendars.filter {
        showsHidden || it.isVisible || it.uid == current || it.uid == selected
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = theme.colors.surface) {
        SheetTitle(stringResource(R.string.calendar_field_calendar))

        Column(
            modifier =
                Modifier.verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(bottom = theme.spacing.medium)
        ) {
            listed.forEach { calendar ->
                val isSelected = calendar.uid == selected

                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = {
                                    onSelect(calendar.uid)
                                    onDismiss()
                                },
                            )
                            .heightIn(min = theme.spacing.touchTarget)
                            .padding(horizontal = theme.spacing.gutter),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
                ) {
                    ColorDot(calendarColor(calendar.color) ?: theme.colors.inkFaint)
                    Text(
                        text = calendar.name,
                        style = MaterialTheme.typography.bodyLarge,
                        color = theme.colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    if (!calendar.isVisible) {
                        Icon(
                            imageVector = Icons.Outlined.VisibilityOff,
                            contentDescription = stringResource(R.string.calendar_is_hidden),
                            tint = theme.colors.inkFaint,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            tint = theme.colors.accent,
                        )
                    }
                }
            }

            if (showsHidden || listed.size < calendars.size) {
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .toggleable(
                                value = showsHidden,
                                role = Role.Checkbox,
                                onValueChange = { showsHidden = it },
                            )
                            .heightIn(min = theme.spacing.touchTarget)
                            .padding(horizontal = theme.spacing.gutter),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
                ) {
                    Checkbox(checked = showsHidden, onCheckedChange = null)
                    Text(
                        text = stringResource(R.string.calendar_show_hidden),
                        style = MaterialTheme.typography.bodyMedium,
                        color = theme.colors.inkSoft,
                    )
                }
            }
        }
    }
}

/** The event's own colour (#223): the web's twenty swatches, and its calendar's as the way back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColorSheet(
    selected: String?,
    calendarColor: Color,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = PlMailTheme.values

    fun pick(value: String?) {
        onSelect(value)
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = theme.colors.surface) {
        SheetTitle(stringResource(R.string.calendar_color))

        Column(
            modifier =
                Modifier.navigationBarsPadding()
                    .padding(horizontal = theme.spacing.gutter)
                    .padding(bottom = theme.spacing.medium),
            verticalArrangement = Arrangement.spacedBy(theme.spacing.small),
        ) {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .selectable(
                            selected = selected == null,
                            role = Role.RadioButton,
                            onClick = { pick(null) },
                        )
                        .heightIn(min = theme.spacing.touchTarget),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
            ) {
                ColorDot(calendarColor)
                Text(
                    text = stringResource(R.string.calendar_color_calendar),
                    style = MaterialTheme.typography.bodyLarge,
                    color = theme.colors.ink,
                    modifier = Modifier.weight(1f),
                )
                if (selected == null) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = theme.colors.accent,
                    )
                }
            }

            EventColor.PICKER.chunked(PER_ROW).forEach { names ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    names.forEach { name ->
                        Swatch(name, isSelected = name == selected) { pick(name) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Swatch(name: String, isSelected: Boolean, onClick: () -> Unit) {
    val theme = PlMailTheme.values
    val label = colorName(name)

    Box(
        modifier =
            Modifier.size(theme.spacing.touchTarget)
                .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
                .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier.size(if (isSelected) theme.spacing.touchTarget else SWATCH)
                    .border(
                        width = 2.dp,
                        color = if (isSelected) theme.colors.ink else Color.Transparent,
                        shape = CircleShape,
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(SWATCH)
                    .background(
                        color = calendarColor(EventColor.hexOf(name)) ?: theme.colors.inkFaint,
                        shape = CircleShape,
                    )
            )
        }
    }
}

@Composable
private fun SheetTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = PlMailTheme.colors.ink,
        modifier =
            Modifier.padding(horizontal = PlMailTheme.spacing.gutter)
                .padding(bottom = PlMailTheme.spacing.small),
    )
}

/** A colour's name to read out; one set elsewhere keeps the name it was stored under. */
@Composable
internal fun colorName(value: String): String =
    COLOR_NAMES[value]?.let { stringResource(it) } ?: value

private val COLOR_NAMES =
    mapOf(
        "crimson" to R.string.calendar_color_crimson,
        "tomato" to R.string.calendar_color_tomato,
        "darkorange" to R.string.calendar_color_darkorange,
        "goldenrod" to R.string.calendar_color_goldenrod,
        "gold" to R.string.calendar_color_gold,
        "yellowgreen" to R.string.calendar_color_yellowgreen,
        "olivedrab" to R.string.calendar_color_olivedrab,
        "seagreen" to R.string.calendar_color_seagreen,
        "mediumseagreen" to R.string.calendar_color_mediumseagreen,
        "lightseagreen" to R.string.calendar_color_lightseagreen,
        "teal" to R.string.calendar_color_teal,
        "darkturquoise" to R.string.calendar_color_darkturquoise,
        "steelblue" to R.string.calendar_color_steelblue,
        "royalblue" to R.string.calendar_color_royalblue,
        "slateblue" to R.string.calendar_color_slateblue,
        "mediumpurple" to R.string.calendar_color_mediumpurple,
        "orchid" to R.string.calendar_color_orchid,
        "mediumvioletred" to R.string.calendar_color_mediumvioletred,
        "palevioletred" to R.string.calendar_color_palevioletred,
        "sienna" to R.string.calendar_color_sienna,
    )

private const val PER_ROW = 5

private val ICON = 22.dp

private val DOT = 14.dp

private val SWATCH = 34.dp

private val ROW_HEIGHT = 56.dp
