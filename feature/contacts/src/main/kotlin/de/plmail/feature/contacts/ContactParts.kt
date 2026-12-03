package de.plmail.feature.contacts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import de.plmail.core.data.ContactPhotoUri
import de.plmail.core.designsystem.PlMailAvatar
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.contacts.CardRelation
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.contacts.ContactLabel
import de.plmail.jmap.contacts.DateLabel

/**
 * A contact's avatar: the coloured initials until the photo is on screen — so a photo still loading
 * and no photo at all look the same, as for [de.plmail.core.ui.SenderAvatar] — and then the photo
 * alone on a plain circle, so a transparent one does not show the initials through it. Coloured by
 * the first address, as the mail list colours a sender, so a person keeps their colour between a
 * conversation and their contact page.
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

    var isShown by remember(card.id, card.updated) { mutableStateOf(false) }

    Box(modifier = sized) {
        // Measured either way, so the box keeps the avatar's size; drawn only without a photo.
        PlMailAvatar(
            seed = seed,
            label = card.initials,
            modifier =
                (if (size != null) Modifier.size(size) else Modifier).alpha(
                    if (isShown) 0f else 1f
                ),
        )
        if (isShown) {
            Box(Modifier.matchParentSize().clip(CircleShape).background(PlMailTheme.colors.raised))
        }
        AsyncImage(
            model = ContactPhotoUri.of(card.id, card.updated),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize().clip(CircleShape),
            onSuccess = {
                isShown = true
                onPhoto()
            },
            onError = { isShown = false },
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

@Composable
internal fun dateLabelName(label: DateLabel): String =
    stringResource(
        when (label) {
            DateLabel.ANNIVERSARY -> R.string.contacts_anniversary
            DateLabel.OTHER -> R.string.contacts_date_other
        }
    )

/**
 * A relation kind from [CardRelation.RELATIONS], in the reader's language; one we do not know as
 * sent.
 */
@Composable
internal fun relationName(relation: String): String =
    RELATION_NAMES[relation]?.let { stringResource(it) } ?: relation

/** A messenger by its own name, which is not translated; "other" is. */
@Composable
internal fun serviceName(service: String): String =
    when (service) {
        "other" -> stringResource(R.string.contacts_label_other)
        "sip" -> "SIP"
        "xmpp" -> "XMPP"
        "aim" -> "AIM"
        "msn" -> "MSN"
        "icq" -> "ICQ"
        "qq" -> "QQ"
        "googleTalk" -> "Google Talk"
        else -> service.replaceFirstChar { it.uppercase() }
    }

private val RELATION_NAMES =
    mapOf(
        "spouse" to R.string.contacts_relation_spouse,
        "partner" to R.string.contacts_relation_partner,
        "child" to R.string.contacts_relation_child,
        "parent" to R.string.contacts_relation_parent,
        "mother" to R.string.contacts_relation_mother,
        "father" to R.string.contacts_relation_father,
        "sibling" to R.string.contacts_relation_sibling,
        "brother" to R.string.contacts_relation_brother,
        "sister" to R.string.contacts_relation_sister,
        "friend" to R.string.contacts_relation_friend,
        "relative" to R.string.contacts_relation_relative,
        "manager" to R.string.contacts_relation_manager,
        "assistant" to R.string.contacts_relation_assistant,
        "other" to R.string.contacts_label_other,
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
