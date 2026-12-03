package de.plmail.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import de.plmail.core.database.SenderPictureUri
import de.plmail.core.designsystem.PlMailAvatar

/**
 * The sender's avatar: their picture where the server has one (#118), the coloured initial where it
 * has not.
 *
 * The initial is always drawn and the picture laid over it, so a picture still loading, one that
 * failed, and none at all all look the same — the letter — rather than a blank circle that fills in
 * later. The picture is decorative; the name beside it is what is read out.
 */
@Composable
fun SenderAvatar(
    seed: String,
    label: String,
    accountKey: String,
    picture: String?,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        PlMailAvatar(seed = seed, label = label)

        if (picture != null) {
            AsyncImage(
                model = SenderPictureUri.of(accountKey, picture),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().clip(CircleShape),
            )
        }
    }
}
