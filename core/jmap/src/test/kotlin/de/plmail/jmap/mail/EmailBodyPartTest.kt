package de.plmail.jmap.mail

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Which parts the reader lists beneath a message and which it leaves inside it.
 *
 * The case that mattered: an accounting package's invoice, a PDF marked `attachment` that also
 * carries a Content-ID. Deciding by the cid alone made it "inline" and the reader showed a message
 * with no attachments at all.
 */
class EmailBodyPartTest {

    @Test
    fun `a part marked attachment is listed even when it has a content id`() {
        val part = EmailBodyPart(disposition = "attachment", cid = "1a0f27f51543350a681")

        assertFalse(part.isInline)
    }

    @Test
    fun `a part marked inline is inline with or without a content id`() {
        assertTrue(EmailBodyPart(disposition = "inline", cid = "logo").isInline)
        assertTrue(EmailBodyPart(disposition = "inline").isInline)
    }

    @Test
    fun `a part with no disposition but a content id is an inline image`() {
        assertTrue(EmailBodyPart(disposition = null, cid = "image001").isInline)
    }

    @Test
    fun `a part with neither is an ordinary attachment`() {
        assertFalse(EmailBodyPart(disposition = null, cid = null).isInline)
        assertEquals(false, EmailBodyPart(disposition = "attachment").isInline)
    }

    // #199: what the reader lists and a forward carries, decided against the body, as the server
    // decides since pl_mail#754.

    @Test
    fun `apple mail's inline file without a content id is listed`() {
        val pdf = EmailBodyPart(type = "application/pdf", name = "scan.pdf", disposition = "inline")

        assertFalse(pdf.isShownIn("<p>See attached.</p>"))
        assertFalse(pdf.isShownIn(null))
    }

    @Test
    fun `an image the body refers to by cid is shown in it, not listed`() {
        val logo = EmailBodyPart(type = "image/png", disposition = "inline", cid = "logo@x")

        assertTrue(logo.isShownIn("<img src=\"cid:logo@x\">"))
    }

    @Test
    fun `a part with a content id the body never refers to is listed`() {
        val image = EmailBodyPart(type = "image/jpeg", disposition = "inline", cid = "unused@x")

        assertFalse(image.isShownIn("<img src=\"cid:other@x\">"))
        assertFalse(image.isShownIn(null))
    }

    @Test
    fun `a calendar invite marked inline stays out of the list`() {
        val invite = EmailBodyPart(type = "text/calendar; method=REQUEST", disposition = "inline")
        val byName = EmailBodyPart(name = "Invite.ICS", disposition = "inline")

        assertTrue(invite.isShownIn(null))
        assertTrue(byName.isShownIn("<p>hi</p>"))
        assertFalse(
            EmailBodyPart(type = "text/calendar", disposition = "attachment").isShownIn(null)
        )
    }
}
