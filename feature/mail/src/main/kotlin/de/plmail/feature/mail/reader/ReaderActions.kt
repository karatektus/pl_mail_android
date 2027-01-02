package de.plmail.feature.mail.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.plmail.feature.mail.R

/** What the reader offers for a message's remote pictures (#57, #289). */
internal sealed interface PicturesState {
    /** Blocked: show them this once, and [canTrust] says whether the sender may be remembered. */
    data class Blocked(val canTrust: Boolean) : PicturesState

    /** Shown because the sender is on the list, so the list is what can be undone. */
    data object Trusted : PicturesState
}

/**
 * The controls under a message's header: its pictures and its original rendering (#289).
 *
 * Two short controls instead of up to three sentence-long buttons. Side by side those left "Show
 * original" a few letters of width, so it broke after nearly every character and pushed the message
 * down. The long sentences now sit in the pictures menu, where they have a line each, and showing
 * pictures once stays apart from trusting the sender, as on the web.
 *
 * A [FlowRow], so that at a large font size the second control moves to its own line rather than
 * being squeezed; the labels never wrap inside themselves.
 *
 * @param pictures null when the message has no pictures to decide on.
 * @param original whether the original is showing; null when the rendering was not changed, so
 *   there is no original to offer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderActionsRow(
    pictures: PicturesState?,
    original: Boolean?,
    onShowImages: () -> Unit,
    onTrustImages: () -> Unit,
    onDistrustImages: () -> Unit,
    onToggleOriginal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (pictures == null && original == null) return

    FlowRow(modifier = modifier) {
        when (pictures) {
            is PicturesState.Blocked ->
                if (pictures.canTrust) {
                    PicturesMenu(
                        blocked = true,
                        items =
                            listOf(
                                R.string.show_remote_images_once to onShowImages,
                                R.string.always_show_remote_images to onTrustImages,
                            ),
                    )
                } else {
                    // One thing to do, so no menu in the way of it.
                    ActionButton(
                        icon = { Icon(Icons.Outlined.HideImage, contentDescription = null) },
                        label = stringResource(R.string.show_remote_images),
                        onClick = onShowImages,
                    )
                }
            PicturesState.Trusted ->
                PicturesMenu(
                    blocked = false,
                    items = listOf(R.string.stop_remote_images to onDistrustImages),
                )
            null -> Unit
        }

        if (original != null) {
            ActionButton(
                icon = {
                    Icon(
                        if (original) Icons.Outlined.Tune else Icons.Outlined.Code,
                        contentDescription = null,
                    )
                },
                label =
                    stringResource(
                        if (original) R.string.show_adapted_short else R.string.show_original_short
                    ),
                description =
                    stringResource(if (original) R.string.show_adapted else R.string.show_original),
                onClick = onToggleOriginal,
            )
        }
    }
}

@Composable
private fun PicturesMenu(blocked: Boolean, items: List<Pair<Int, () -> Unit>>) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val state =
        stringResource(
            if (blocked) R.string.remote_images_blocked else R.string.remote_images_trusted
        )

    Box {
        ActionButton(
            icon = {
                Icon(
                    if (blocked) Icons.Outlined.HideImage else Icons.Outlined.Image,
                    contentDescription = null,
                )
            },
            label = stringResource(R.string.remote_images),
            description = state,
            trailing = {
                Icon(
                    Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = { isOpen = true },
        )

        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            items.forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        isOpen = false
                        action()
                    },
                )
            }
        }
    }
}

@Composable
private fun ActionButton(
    icon: @Composable () -> Unit,
    label: String,
    onClick: () -> Unit,
    description: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val semantics =
        if (description != null) Modifier.semantics { contentDescription = description }
        else Modifier

    TextButton(onClick = onClick, modifier = semantics) {
        Box(modifier = Modifier.size(18.dp)) { icon() }
        Spacer(Modifier.width(6.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing?.invoke()
    }
}
