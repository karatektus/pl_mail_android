package de.plmail.feature.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import de.plmail.core.designsystem.AiSparkle
import de.plmail.core.designsystem.PlMailTheme

/**
 * The composer's bar: back, then what can be done to the message, Send last but one.
 *
 * **No title on screen**, and that is the redesign. "New message" sat between the back arrow and
 * five actions, and on a phone it got what they left: "Neue Nachricht" broke over three lines at
 * 411dp. The From and To lines under it already say what this screen is, as they do in Gmail, so
 * the words went rather than an action. TalkBack still hears it, as the pane's title.
 *
 * Send is the one action in the accent, so it is found without reading the row. The writing help,
 * where the server offers it, comes first, as ✦ in the AI gradient.
 *
 * [encryption] is the lock and the panel anchored to it, null where encryption does not apply;
 * [overflow] is the menu button and whatever it anchors, both owned by the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ComposeTopBar(
    canSend: Boolean,
    onBack: () -> Unit,
    onInsertImage: () -> Unit,
    onAttach: () -> Unit,
    onSend: () -> Unit,
    encryption: (@Composable () -> Unit)?,
    overflow: @Composable () -> Unit,
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    /** What the attach button anchors: the "from this phone or a connection" menu (#176). */
    attachMenu: @Composable () -> Unit = {},
    /** "Help me write" (#184), null where the server offers no writing help. */
    onWritingHelp: (() -> Unit)? = null,
) {
    val title = stringResource(R.string.compose_title)

    TopAppBar(
        windowInsets = windowInsets,
        modifier = Modifier.semantics { paneTitle = title },
        title = {},
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.compose_back),
                )
            }
        },
        actions = {
            // First among the actions, in the AI gradient: the one control that asks a model.
            onWritingHelp?.let {
                val label = stringResource(R.string.compose_ai_label)
                IconButton(
                    onClick = it,
                    modifier = Modifier.semantics { contentDescription = label },
                ) {
                    AiSparkle()
                }
            }

            IconButton(onClick = onInsertImage) {
                Icon(
                    imageVector = Icons.Outlined.Image,
                    contentDescription = stringResource(R.string.compose_insert_image),
                )
            }

            Box {
                IconButton(onClick = onAttach) {
                    Icon(
                        imageVector = Icons.Filled.AttachFile,
                        contentDescription = stringResource(R.string.compose_attach),
                    )
                }

                attachMenu()
            }

            encryption?.invoke()

            IconButton(onClick = onSend, enabled = canSend) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.compose_send),
                    tint = if (canSend) PlMailTheme.colors.accent else PlMailTheme.colors.inkMuted,
                )
            }

            overflow()
        },
    )
}
