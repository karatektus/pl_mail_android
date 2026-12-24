package de.plmail.core.data

import de.plmail.jmap.mail.EmailAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonNull

/** #264: where replies to a message go. */
class ReplyToTest {

    private val office = identity("1", listOf("team@example.org"))
    private val private = identity("2", listOf("me@example.org", "Team@example.org"))
    private val plain = identity("3", emptyList())
    private val draft = ComposeDraft(accountKey = "a", identityId = "1")

    private fun identity(id: String, replyTo: List<String>) =
        SendIdentity(
            accountKey = "a",
            accountName = "A",
            identityId = id,
            name = null,
            email = "$id@example.org",
            replyTo = replyTo,
            takesReplyTo = true,
        )

    private fun ComposeDraft.addresses() = replyTo.map { it.email }

    @Test
    fun `a new message starts with its address's default`() {
        assertEquals(listOf("team@example.org"), draft.switchingDefaults(null, office).addresses())
    }

    @Test
    fun `changing From trades the defaults and keeps what was typed`() {
        val started = draft.switchingDefaults(null, office)
        val typed = started.copy(replyTo = started.replyTo + EmailAddress(email = "x@y.org"))

        assertEquals(listOf("x@y.org"), typed.switchingDefaults(office, plain).addresses())
        assertEquals(
            listOf("team@example.org", "x@y.org", "me@example.org"),
            typed.switchingDefaults(office, private).addresses(),
        )
    }

    @Test
    fun `it is no recipient and no content`() {
        val opened = draft.switchingDefaults(null, office)

        assertFalse(opened.hasRecipients)
        assertTrue(opened.isEmpty(""))
    }

    @Test
    fun `a save names it, clears it, and says nothing to a server without it`() {
        val opened = draft.switchingDefaults(null, office)

        assertEquals(
            """[{"email":"team@example.org"}]""",
            opened.toPatch(null, withReplyTo = true).toJson()["replyTo"].toString(),
        )
        assertEquals(JsonNull, draft.toPatch(null, withReplyTo = true).toJson()["replyTo"])
        assertNull(opened.toPatch(null).toJson()["replyTo"])
        assertEquals(opened.replyTo, opened.toWire(emptyList()).replyTo)
        assertFalse(opened.sameContentAs(draft))
    }
}
