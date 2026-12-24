package de.plmail.jmap.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A shared mailbox's `urn:plmail:params:jmap:shared-mailbox` entry (#225, pl_mail#1068): whose it
 * is, and what this person may do in it.
 *
 * Only on accounts that are not the person's own (`isPersonal: false`); its absence means the
 * account is theirs. The rest of the entry (sending, addresses) is #193's.
 *
 * **[owner] may be null.** An organisation mailbox (pl_mail#1092) belongs to nobody: the server
 * keeps a hidden holder for it, never names that holder, and sends `owner: null` with
 * `organisation: true`. A personal mailbox whose owner cannot be named arrives the same way without
 * the flag. Everything that draws an owner goes through [ownership], which has an answer for all
 * three.
 */
data class SharedMailboxCapability(
    /** Nobody owns it: an administrator set it up for the organisation (pl_mail#1092). */
    val isOrganisation: Boolean = false,
    val owner: Owner? = null,
    /** `read`, `organize` or null for none: what this person may do with its mail. */
    val mail: String? = null,
    /** Manage: everything, including signing the mailbox in again (pl_mail#1093). */
    val manage: Boolean = false,
    /** Mark read and star. */
    val mayFlag: Boolean = false,
    val mayDraft: Boolean = false,
    val maySend: Boolean = false,
    /** `none`, `draft`, `on_behalf` or `as`. */
    val send: String? = null,
    /**
     * Everyone on the mailbox, the owner first (#255, pl_mail#1070): the names behind presence,
     * assignment and who wrote a message.
     */
    val people: List<Person> = emptyList(),
) {
    /** Archive, delete, move, label. */
    val mayOrganize: Boolean
        get() = manage || mail == "organize"

    /** The mailbox's owner, as the server names them. [name] is never blank. */
    data class Owner(val id: String, val name: String, val email: String)

    /** Somebody on the mailbox. [mayBeAssigned] is whom `Thread/set assigneeId` accepts. */
    data class Person(val id: String, val name: String, val mayBeAssigned: Boolean)

    /** What to say about whose mailbox this is. Never a blank name. */
    sealed interface Ownership {
        data object Organisation : Ownership

        data class Person(val name: String) : Ownership

        /** Shared, but the server names no owner. Said as "shared", never as an empty name. */
        data object Unnamed : Ownership
    }

    val ownership: Ownership
        get() =
            when {
                isOrganisation -> Ownership.Organisation
                owner != null -> Ownership.Person(owner.name)
                else -> Ownership.Unnamed
            }

    companion object {
        fun from(json: JsonObject): SharedMailboxCapability =
            SharedMailboxCapability(
                isOrganisation = json["organisation"]?.flag() ?: false,
                owner = (json["owner"] as? JsonObject)?.let(::owner),
                mail = json["mail"]?.text(),
                manage = json["manage"]?.flag() ?: false,
                mayFlag = json["mayFlag"]?.flag() ?: false,
                mayDraft = json["mayDraft"]?.flag() ?: false,
                maySend = json["maySend"]?.flag() ?: false,
                send = json["send"]?.text(),
                people =
                    (json["people"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonObject)?.let(::person) }
                        .orEmpty(),
            )

        private fun person(json: JsonObject): Person? {
            val id = json["id"]?.text() ?: return null
            val name = json["name"]?.text() ?: return null

            return Person(id, name, json["mayBeAssigned"]?.flag() ?: false)
        }

        /** An owner with neither a name nor an address is no owner to show. */
        private fun owner(json: JsonObject): Owner? {
            val email = json["email"]?.text().orEmpty()
            val name =
                json["name"]?.text()
                    ?: email.ifEmpty {
                        return null
                    }

            return Owner(id = json["id"]?.text().orEmpty(), name = name, email = email)
        }
    }
}

/** A string value, or null for anything else — `JsonNull` included, whose content is "null". */
private fun JsonElement.text(): String? =
    (this as? JsonPrimitive)
        ?.takeIf { it !is JsonNull && it.isString }
        ?.content
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

private fun JsonElement.flag(): Boolean? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toBooleanStrictOrNull()
