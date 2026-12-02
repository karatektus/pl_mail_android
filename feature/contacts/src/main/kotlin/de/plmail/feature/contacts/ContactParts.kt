package de.plmail.feature.contacts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import de.plmail.core.data.ContactPhotoUri
import de.plmail.core.designsystem.PlMailAvatar
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.contacts.ContactLabel

/**
 * A contact's avatar: the coloured initials, with the photo laid over them when there is one — so a
 * photo still loading and no photo at all look the same, as for [de.plmail.core.ui.SenderAvatar].
 * Coloured by the first address, as the mail list colours a sender, so a person keeps their colour
 * between a conversation and their contact page.
 */
@Composable
internal fun ContactAvatar(
    card: ContactCard,
    modifier: Modifier = Modifier,
    size: Dp? = null,
    /** Called once the photo is on screen; a card without one never calls it. */
    onPhoto: () -> Unit = {},
) {
    val seed = card.emails.firstOrNull()?.address ?: card.displayName
    val sized = if (size != null) modifier.size(size) else modifier

    Box(modifier = sized) {
        PlMailAvatar(
            seed = seed,
            label = card.initials,
            modifier = if (size != null) Modifier.size(size) else Modifier,
        )
        AsyncImage(
            model = ContactPhotoUri.of(card.id, card.updated),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize().clip(CircleShape),
            onSuccess = { onPhoto() },
        )
    }
}

@Composable
internal fun labelName(label: ContactLabel): String =
    stringResource(
        when (label) {
            ContactLabel.HOME -> R.string.contacts_label_home
            ContactLabel.WORK -> R.string.contacts_label_work
            ContactLabel.MOBILE -> R.string.contacts_label_mobile
            ContactLabel.OTHER -> R.string.contacts_label_other
        }
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun barColors() =
    TopAppBarDefaults.topAppBarColors(
        containerColor = PlMailTheme.colors.surface,
        scrolledContainerColor = PlMailTheme.colors.surface,
        titleContentColor = PlMailTheme.colors.ink,
        navigationIconContentColor = PlMailTheme.colors.inkSoft,
        actionIconContentColor = PlMailTheme.colors.inkSoft,
    )
