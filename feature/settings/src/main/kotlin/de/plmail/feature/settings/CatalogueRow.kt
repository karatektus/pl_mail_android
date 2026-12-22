package de.plmail.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.plmail.core.data.SettingOutcome
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.methods.SettingOption
import de.plmail.jmap.methods.UserSetting
import java.math.BigDecimal
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * One setting, drawn by its type (#234). Labels, choices, limits and refusals are the server's; a
 * type this app does not know is a link to the web, as the server's documentation asks.
 */
@Composable
internal fun CatalogueRow(setting: UserSetting, actions: CatalogueActions) {
    val editor = actions.editor(setting)
    val set = { value: JsonElement -> actions.onSet(setting.id, value) }

    Column(modifier = Modifier.fillMaxWidth().padding(PADDING)) {
        when {
            editor != null -> LinkRow(setting, leavesApp = false, onClick = editor)
            setting.type == UserSetting.BOOLEAN -> BooleanRow(setting, set)
            setting.type == UserSetting.CHOICE -> ChoiceSettingRow(setting, set)
            setting.type == UserSetting.NUMBER -> NumberRow(setting, set)
            setting.type == UserSetting.TEXT -> TextRow(setting, set)
            setting.type == UserSetting.COLOR -> ColorRow(setting, set)
            else ->
                LinkRow(
                    setting,
                    leavesApp = true,
                    onClick = { setting.url?.let(actions.openUrl) },
                )
        }

        actions.problems[setting.id]?.let { problem ->
            Text(
                text =
                    (problem as? SettingOutcome.Refused)?.reason
                        ?: stringResource(R.string.settings_not_saved),
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.danger,
                modifier = Modifier.padding(top = PlMailTheme.spacing.tiny),
            )
        }
    }
}

private val PADDING = androidx.compose.foundation.layout.PaddingValues(16.dp, 8.dp)

/** The name, and under it what the server says about it: why it is off, where it is. */
@Composable
private fun Words(setting: UserSetting, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = setting.label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (setting.enabled) PlMailTheme.colors.ink else PlMailTheme.colors.inkMuted,
        )
        Hint(setting)
    }
}

@Composable
private fun Hint(setting: UserSetting) {
    val hint = setting.disabledReason?.takeIf { !setting.enabled } ?: setting.hint

    hint
        ?.takeIf { it.isNotBlank() }
        ?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
            )
        }
}

@Composable
private fun BooleanRow(setting: UserSetting, onSet: (JsonElement) -> Unit) {
    Toggle(
        title = setting.label,
        body =
            (setting.disabledReason?.takeIf { !setting.enabled } ?: setting.hint)?.takeIf {
                it.isNotBlank()
            },
        isOn = (setting.value as? JsonPrimitive)?.booleanOrNull == true,
        onChange = { onSet(JsonPrimitive(it)) },
        isEnabled = setting.enabled,
    )
}

@Composable
private fun LinkRow(setting: UserSetting, leavesApp: Boolean, onClick: () -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = PlMailTheme.spacing.touchTarget),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
    ) {
        Words(setting, Modifier.weight(1f))
        if (leavesApp) {
            WebBadge()
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = PlMailTheme.colors.inkFaint,
            )
        }
    }
}

/** The choices with "none of them" first where the server allows it, under the server's name. */
internal fun UserSetting.choices(): List<SettingOption> =
    if (nullable) listOf(SettingOption(JsonNull, nullLabel.orEmpty())) + options else options

@Composable
private fun ChoiceSettingRow(setting: UserSetting, onSet: (JsonElement) -> Unit) {
    val choices = setting.choices()
    val chosen = choices.firstOrNull { it.value == setting.value }
    var open by rememberSaveable(setting.id) { mutableStateOf(false) }

    Box {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .clickable(
                        enabled = setting.enabled,
                        role = Role.DropdownList,
                        onClick = { open = true },
                    )
                    .heightIn(min = PlMailTheme.spacing.touchTarget),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
        ) {
            Words(setting, Modifier.weight(1f))
            Text(
                text = chosen?.label.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = PlMailTheme.colors.accent,
                modifier = Modifier.widthIn(max = 160.dp),
            )
            Icon(
                imageVector = Icons.Outlined.UnfoldMore,
                contentDescription = null,
                tint = PlMailTheme.colors.inkFaint,
            )
        }

        if (choices.size <= MENU_LIMIT) {
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                choices.forEach { option ->
                    DropdownMenuItem(
                        text = { OptionWords(option) },
                        trailingIcon = if (option == chosen) ({ Tick() }) else null,
                        onClick = {
                            open = false
                            onSet(option.value)
                        },
                    )
                }
            }
        }
    }

    if (open && choices.size > MENU_LIMIT) {
        ChoiceDialog(
            title = setting.label,
            choices = choices,
            chosen = chosen,
            onChoose = {
                open = false
                onSet(it.value)
            },
            onDismiss = { open = false },
        )
    }
}

/** More choices than this are searched rather than scrolled through: time zones, languages. */
private const val MENU_LIMIT = 10

@Composable
private fun OptionWords(option: SettingOption) {
    Column {
        Text(option.label)
        option.hint?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
            )
        }
    }
}

@Composable
private fun Tick() {
    Icon(
        imageVector = Icons.Outlined.Check,
        contentDescription = null,
        tint = PlMailTheme.colors.accent,
    )
}

@Composable
private fun ChoiceDialog(
    title: String,
    choices: List<SettingOption>,
    chosen: SettingOption?,
    onChoose: (SettingOption) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    // "new york" has to find "America/New_York".
    val found =
        remember(choices, query) {
            val words = query.lowercase().split(' ').filter { it.isNotBlank() }
            choices.filter { option ->
                val text = option.label.replace('_', ' ').lowercase()
                words.all { it in text }
            }
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlMailTheme.colors.raised,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.settings_search_choices)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.height(360.dp)) {
                    items(found) { option ->
                        Row(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clickable(role = Role.RadioButton) { onChoose(option) }
                                    .heightIn(min = PlMailTheme.spacing.touchTarget),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) { OptionWords(option) }
                            if (option == chosen) Tick()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) }
        },
    )
}

/** [text] on a setting's [step]: whole where the step is, and never `30.0`. */
internal fun UserSetting.number(value: Double): JsonPrimitive {
    val step = step?.takeIf { it > 0 } ?: 1.0
    val from = min ?: 0.0
    val snapped =
        BigDecimal.valueOf(((value - from) / step).roundToLong())
            .multiply(BigDecimal.valueOf(step))
            .add(BigDecimal.valueOf(from))
            .stripTrailingZeros()

    return if (snapped.scale() <= 0) JsonPrimitive(snapped.toLong())
    else JsonPrimitive(snapped.toDouble())
}

@Composable
private fun NumberRow(setting: UserSetting, onSet: (JsonElement) -> Unit) {
    val value = (setting.value as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull
    val fallback =
        (setting.default as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull
            ?: setting.min
            ?: 0.0

    // Named before the switch: "Forever" on its own says nothing about what.
    Words(setting)
    if (setting.nullable) {
        Toggle(
            title = setting.nullLabel.orEmpty(),
            body = null,
            isOn = value == null,
            onChange = { never -> onSet(if (never) JsonNull else setting.number(fallback)) },
            isEnabled = setting.enabled,
        )
        if (value == null) return
    }

    val shown = value ?: fallback
    val isFraction = (setting.step ?: 1.0) < 1.0

    if (isFraction && setting.min != null && setting.max != null) {
        SlidingNumber(setting, shown, onSet)
    } else {
        SteppedNumber(setting, shown, onSet)
    }
}

/** Written on release: a slider reports every pixel, and each would be a request. */
@Composable
private fun SlidingNumber(setting: UserSetting, value: Double, onSet: (JsonElement) -> Unit) {
    var dragging by remember(value) { mutableFloatStateOf(value.toFloat()) }

    Column {
        Text(
            text = setting.number(dragging.toDouble()).content,
            style = MaterialTheme.typography.labelMedium,
            color = PlMailTheme.colors.inkMuted,
        )
        Slider(
            value = dragging,
            onValueChange = { dragging = it },
            onValueChangeFinished = { onSet(setting.number(dragging.toDouble())) },
            valueRange = (setting.min ?: 0.0).toFloat()..(setting.max ?: 1.0).toFloat(),
            enabled = setting.enabled,
            modifier = Modifier.semantics { contentDescription = setting.label },
            colors =
                SliderDefaults.colors(
                    thumbColor = PlMailTheme.colors.accent,
                    activeTrackColor = PlMailTheme.colors.accent,
                    inactiveTrackColor = PlMailTheme.colors.line,
                ),
        )
    }
}

/**
 * Typed or stepped. The buttons stop at the limits; what is typed is sent as it is, because saying
 * no to it, and why, is the server's.
 */
@Composable
private fun SteppedNumber(setting: UserSetting, value: Double, onSet: (JsonElement) -> Unit) {
    val stored = setting.number(value).content
    var typed by rememberSaveable(stored) { mutableStateOf(stored) }
    val step = setting.step ?: 1.0
    val commit = {
        val number = typed.trim().replace(',', '.').toDoubleOrNull()
        if (number == null) typed = stored else if (typed != stored) onSet(setting.number(number))
    }

    Column(verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.tiny)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onSet(setting.number(value - step)) },
                enabled = setting.enabled && value > (setting.min ?: Double.NEGATIVE_INFINITY),
            ) {
                Icon(
                    Icons.Outlined.Remove,
                    contentDescription = stringResource(R.string.settings_less, setting.label),
                )
            }
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                enabled = setting.enabled,
                singleLine = true,
                suffix = setting.unit?.let { { Text(it) } },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { commit() }),
                modifier = Modifier.weight(1f).semantics { contentDescription = setting.label },
            )
            IconButton(
                onClick = { onSet(setting.number(value + step)) },
                enabled = setting.enabled && value < (setting.max ?: Double.POSITIVE_INFINITY),
            ) {
                Icon(
                    Icons.Outlined.Add,
                    contentDescription = stringResource(R.string.settings_more, setting.label),
                )
            }
        }
        if (typed != stored) SaveButton(onClick = commit)
    }
}

@Composable
private fun TextRow(setting: UserSetting, onSet: (JsonElement) -> Unit) {
    val stored = (setting.value as? JsonPrimitive)?.contentOrNull.orEmpty()
    var typed by rememberSaveable(setting.id, stored) { mutableStateOf(stored) }
    val save = { onSet(JsonPrimitive(typed)) }

    Column(verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.tiny)) {
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = setting.maxLength?.let(it::take) ?: it },
            label = { Text(setting.label) },
            enabled = setting.enabled,
            singleLine = !setting.multiline,
            minLines = if (setting.multiline) 3 else 1,
            keyboardOptions =
                KeyboardOptions(
                    imeAction = if (setting.multiline) ImeAction.Default else ImeAction.Done
                ),
            keyboardActions = KeyboardActions(onDone = { save() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Hint(setting)
        if (typed != stored) SaveButton(onClick = save)
    }
}

@Composable
private fun SaveButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.settings_save)) }
}

/** `#rrggbb`, or null for anything else. */
internal fun parseColor(hex: String): Color? =
    hex.trim()
        .removePrefix("#")
        .takeIf { it.length == 6 }
        ?.toLongOrNull(16)
        ?.let {
            Color(0xFF000000 or it)
        }

@Composable
private fun ColorRow(setting: UserSetting, onSet: (JsonElement) -> Unit) {
    val hex = (setting.value as? JsonPrimitive)?.contentOrNull.orEmpty()
    var open by rememberSaveable(setting.id) { mutableStateOf(false) }

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clickable(enabled = setting.enabled, role = Role.Button) { open = true }
                .semantics { stateDescription = hex }
                .heightIn(min = PlMailTheme.spacing.touchTarget),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
    ) {
        Words(setting, Modifier.weight(1f))
        Swatch(parseColor(hex) ?: Color.Transparent)
    }

    if (open) {
        ColorDialog(
            title = setting.label,
            initial = parseColor(hex) ?: PlMailTheme.colors.accent,
            onChoose = {
                open = false
                onSet(JsonPrimitive(it))
            },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun Swatch(color: Color) {
    Box(
        modifier =
            Modifier.size(32.dp)
                .background(color, CircleShape)
                .border(1.dp, PlMailTheme.colors.lineStrong, CircleShape)
    )
}

/** Hue, strength and brightness, and the hex value for somebody who has one to paste. */
@Composable
private fun ColorDialog(
    title: String,
    initial: Color,
    onChoose: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var hex by rememberSaveable { mutableStateOf(initial.toHex()) }
    // Kept apart from the hex: grey has no hue, and dragging back from it has
    // to return to the one that was there.
    var hsv by remember {
        mutableStateOf(
            FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toArgb(), it) }
        )
    }
    val change = { index: Int, value: Float ->
        hsv = hsv.copyOf().also { it[index] = value }
        hex = Color(android.graphics.Color.HSVToColor(hsv)).toHex()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlMailTheme.colors.raised,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
                ) {
                    Swatch(parseColor(hex) ?: Color.Transparent)
                    OutlinedTextField(
                        value = hex,
                        onValueChange = { typed ->
                            hex = typed
                            parseColor(typed)?.let { color ->
                                hsv =
                                    FloatArray(3).also {
                                        android.graphics.Color.colorToHSV(color.toArgb(), it)
                                    }
                            }
                        },
                        isError = parseColor(hex) == null,
                        singleLine = true,
                        modifier = Modifier.weight(1f).semantics { contentDescription = title },
                    )
                }
                ColorSlider(stringResource(R.string.settings_color_hue), hsv[0], 360f) {
                    change(0, it)
                }
                ColorSlider(stringResource(R.string.settings_color_strength), hsv[1], 1f) {
                    change(1, it)
                }
                ColorSlider(stringResource(R.string.settings_color_brightness), hsv[2], 1f) {
                    change(2, it)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = parseColor(hex) != null,
                onClick = { parseColor(hex)?.let { onChoose(it.toHex()) } },
            ) {
                Text(stringResource(R.string.settings_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) }
        },
    )
}

@Composable
private fun ColorSlider(name: String, value: Float, max: Float, onChange: (Float) -> Unit) {
    Column {
        Text(
            text = name,
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.inkMuted,
        )
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = 0f..max,
            modifier = Modifier.semantics { contentDescription = name },
        )
    }
}

private fun Color.toHex(): String = "#%06x".format(java.util.Locale.ROOT, toArgb() and 0xFFFFFF)
