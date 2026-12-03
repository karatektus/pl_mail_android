package de.plmail.feature.contacts

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import de.plmail.core.designsystem.PlMailTheme

/*
 * The editor's pieces. A field shows what it is for as its placeholder rather than as a label
 * above it, as the web's do: a contact with ten details is then ten lines, not twenty.
 */

/**
 * One kind of detail: its name, and what is under it. Beside each other where the window is wide
 * enough — the web's label column — and the name above its fields on a phone held upright.
 */
@Composable
internal fun EditorRow(label: String, wide: Boolean, content: @Composable () -> Unit) {
    val theme = PlMailTheme.values

    if (wide) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = theme.colors.inkMuted,
                modifier = Modifier.width(LABEL_COLUMN).padding(top = theme.spacing.large),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(theme.spacing.small),
            ) {
                content()
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = theme.colors.inkMuted,
                modifier = Modifier.padding(top = theme.spacing.small),
            )
            content()
        }
    }
}

/**
 * A compact outlined field: its name inside while it is empty, and on its border once it holds
 * something, so a filled form still says what each value is — in the height of one line.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Field(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    singleLine: Boolean = true,
    isError: Boolean = false,
) {
    val theme = PlMailTheme.values
    val interaction = remember { MutableInteractionSource() }
    val colors = OutlinedTextFieldDefaults.colors()

    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth().heightIn(min = FIELD_HEIGHT),
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = theme.colors.ink),
        cursorBrush = SolidColor(theme.colors.accent),
        keyboardOptions = KeyboardOptions(capitalization = capitalization, keyboardType = keyboard),
        interactionSource = interaction,
        decorationBox = { inner ->
            OutlinedTextFieldDefaults.DecorationBox(
                value = value,
                innerTextField = inner,
                enabled = true,
                singleLine = singleLine,
                visualTransformation = VisualTransformation.None,
                interactionSource = interaction,
                isError = isError,
                label = { Text(placeholder, maxLines = 1) },
                colors = colors,
                contentPadding =
                    OutlinedTextFieldDefaults.contentPadding(
                        top = FIELD_PADDING,
                        bottom = FIELD_PADDING,
                    ),
                container = {
                    OutlinedTextFieldDefaults.Container(
                        enabled = true,
                        isError = isError,
                        interactionSource = interaction,
                        colors = colors,
                    )
                },
            )
        },
    )
}

/** What a row is — home, work, a relation — as a button that opens the choices. */
@Composable
internal fun <T> ChoiceButton(
    selected: T,
    options: List<T>,
    name: @Composable (T) -> String,
    onPick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }

    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.widthIn(min = CHOICE_WIDTH)) {
            Text(name(selected), maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(name(option)) },
                    onClick = {
                        open = false
                        onPick(option)
                    },
                )
            }
        }
    }
}

@Composable
internal fun RemoveButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Filled.Close, stringResource(R.string.contacts_remove))
    }
}

/**
 * A list of rows that ends in an empty one: typing into it makes a row, so there is no "Add" button
 * to find — the web's email and phone rows.
 */
@Composable
internal fun <T> GrowingRows(
    items: List<T>,
    blank: T,
    onChange: (List<T>) -> Unit,
    row:
        @Composable
        (item: T, isBlankRow: Boolean, change: (T) -> Unit, remove: (() -> Unit)?) -> Unit,
) {
    items.forEachIndexed { index, item ->
        row(
            item,
            false,
            { changed -> onChange(items.toMutableList().also { it[index] = changed }) },
            { onChange(items.filterIndexed { i, _ -> i != index }) },
        )
    }
    row(blank, true, { typed -> onChange(items + typed) }, null)
}

/** A row of a list made from the chips: its rows, and one more on request. */
@Composable
internal fun <T> AddedRows(
    items: List<T>,
    onChange: (List<T>) -> Unit,
    row: @Composable (item: T, change: (T) -> Unit, remove: () -> Unit) -> Unit,
) {
    items.forEachIndexed { index, item ->
        row(
            item,
            { changed -> onChange(items.toMutableList().also { it[index] = changed }) },
            { onChange(items.filterIndexed { i, _ -> i != index }) },
        )
    }
}

/**
 * A date as the web takes it: day, month and an optional year, as `YYYY-MM-DD` or `--MM-DD`. A
 * half-typed date is kept as typed, and the save says it is not one yet.
 */
@Composable
internal fun DateFields(
    value: String,
    onChange: (String) -> Unit,
    isError: Boolean,
    modifier: Modifier = Modifier,
) {
    val theme = PlMailTheme.values
    // The boxes hold what was typed; the value is the date they make, padded as the card wants it.
    val start = remember { dateParts(value) }
    var year by remember { mutableStateOf(start.first) }
    var month by remember { mutableStateOf(start.second) }
    var day by remember { mutableStateOf(start.third) }

    fun send() = onChange(joinDate(year, month, day))

    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
        Field(
            value = day,
            onChange = {
                day = it.filter(Char::isDigit).take(2)
                send()
            },
            placeholder = stringResource(R.string.contacts_day),
            keyboard = KeyboardType.Number,
            isError = isError,
            modifier = Modifier.weight(1f),
        )
        Field(
            value = month,
            onChange = {
                month = it.filter(Char::isDigit).take(2)
                send()
            },
            placeholder = stringResource(R.string.contacts_month),
            keyboard = KeyboardType.Number,
            isError = isError,
            modifier = Modifier.weight(1f),
        )
        Field(
            value = year,
            onChange = {
                year = it.filter(Char::isDigit).take(4)
                send()
            },
            placeholder = stringResource(R.string.contacts_year),
            keyboard = KeyboardType.Number,
            isError = isError,
            modifier = Modifier.weight(1.4f),
        )
    }
}

/** Day, month and year as typed, as `YYYY-MM-DD` or `--MM-DD`; blank when all three are. */
internal fun joinDate(year: String, month: String, day: String): String {
    if (year.isBlank() && month.isBlank() && day.isBlank()) return ""

    fun pad(text: String) = if (text.length == 1) "0$text" else text

    return "${year.ifBlank { "-" }}-${pad(month)}-${pad(day)}"
}

/** `YYYY-MM-DD` or `--MM-DD` as (year, month, day), without the zero padding. */
internal fun dateParts(value: String): Triple<String, String, String> {
    if (value.isBlank()) return Triple("", "", "")

    val noYear = value.startsWith("--")
    val parts = (if (noYear) value.removePrefix("--") else value).split('-')
    val numbers = if (noYear) listOf("") + parts else parts

    fun unpad(text: String) = text.toIntOrNull()?.toString() ?: text

    return Triple(
        numbers.getOrNull(0).orEmpty(),
        unpad(numbers.getOrNull(1).orEmpty()),
        unpad(numbers.getOrNull(2).orEmpty()),
    )
}

private val LABEL_COLUMN = 128.dp
private val FIELD_HEIGHT = 44.dp
private val FIELD_PADDING = 10.dp

/** Wide enough for "Mobile" and "Andere", so the rows' fields end in one line. */
private val CHOICE_WIDTH = 92.dp
