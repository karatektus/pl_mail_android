package de.plmail.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import de.plmail.core.database.SenderPictureUri
import de.plmail.core.designsystem.PlMailAvatar
import de.plmail.core.designsystem.PlMailTheme

/**
 * The sender's avatar: their picture where the server has one (#118), the coloured initial where it
 * has not.
 *
 * The initial is drawn until the picture is on screen, so a picture still loading, one that failed,
 * and none at all all look the same — the letter — rather than a blank circle that fills in later.
 * Not under it once it is: a logo with a transparent background showed the letter through it. A
 * shown picture sits on a plain circle instead. The picture is decorative; the name beside it is
 * what is read out.
 */
@Composable
fun SenderAvatar(
    seed: String,
    label: String,
    accountKey: String,
    picture: String?,
    modifier: Modifier = Modifier,
) {
    var isShown by remember(accountKey, picture) { mutableStateOf(false) }

    Box(modifier = modifier) {
        // Measured either way, so the box keeps the avatar's size; drawn only without a picture.
        PlMailAvatar(
            seed = seed,
            label = label,
            modifier = Modifier.alpha(if (isShown) 0f else 1f),
        )

        if (isShown) {
            Box(Modifier.matchParentSize().clip(CircleShape).background(PlMailTheme.colors.raised))
        }

        if (picture != null) {
            AsyncImage(
                model = SenderPictureUri.of(accountKey, picture),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().clip(CircleShape),
                onSuccess = { isShown = true },
                onError = { isShown = false },
            )
        }
    }
}
