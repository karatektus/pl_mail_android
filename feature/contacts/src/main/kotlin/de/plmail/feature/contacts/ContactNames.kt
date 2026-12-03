package de.plmail.feature.contacts

import de.plmail.jmap.contacts.CardEmail
import de.plmail.jmap.contacts.ContactDraft

/*
 * The editor's one name field and the parts behind it, as on the web (contacts/fields.js): the
 * name is typed whole, and its first and last name fill themselves while they still follow it.
 * Once a part is typed by hand it no longer does, and the name is left as written.
 */

/** "Ada Augusta Lovelace" as first and last name: the last word, and everything before it. */
internal fun splitName(name: String): Pair<String, String> {
    val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    return when (words.size) {
        0 -> "" to ""
        1 -> words[0] to ""
        else -> words.dropLast(1).joinToString(" ") to words.last()
    }
}

/** Whether the first and last name are still what [displayName] splits into, or empty. */
internal fun ContactDraft.partsFollowName(): Boolean =
    (givenName.isBlank() && surname.isBlank()) ||
        splitName(displayName) == (givenName.trim() to surname.trim())

/** The draft with [name] typed into the name field, and the parts following it when they did. */
internal fun ContactDraft.withDisplayName(name: String): ContactDraft {
    if (!partsFollowName() || "@" in name) return copy(displayName = name)

    val (given, last) = splitName(name)

    return copy(displayName = name, givenName = given, surname = last)
}

/**
 * The draft with a new first and last name, and the name following them while it is still the two
 * of them — as it is when nobody has typed one of their own.
 */
internal fun ContactDraft.withName(given: String, surname: String): ContactDraft {
    val was = listOf(givenName, this.surname).filter { it.isNotBlank() }.joinToString(" ")
    val follows = displayName.isBlank() || displayName.trim() == was
    val now = listOf(given, surname).map(String::trim).filter { it.isNotEmpty() }.joinToString(" ")

    return copy(
        givenName = given,
        surname = surname,
        displayName = if (follows) now else displayName,
    )
}

/** A new contact for somebody a message came from: their name, split, and the address. */
internal fun prefilled(name: String?, address: String?): ContactDraft {
    val draft =
        ContactDraft(
            emails =
                address?.trim()?.takeIf { it.isNotEmpty() }?.let { listOf(CardEmail(it)) }.orEmpty()
        )
    val typed = name?.trim()?.takeUnless { it.isEmpty() || "@" in it } ?: return draft

    return draft.withDisplayName(typed)
}
