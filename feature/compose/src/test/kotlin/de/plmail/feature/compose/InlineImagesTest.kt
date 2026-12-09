package de.plmail.feature.compose

import com.mohamedrejeb.richeditor.model.RichTextState
import de.plmail.jmap.mail.EmailBodyPart
import de.plmail.jmap.protocol.BlobId
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #153: images in a message's text, as the composer holds and sends them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InlineImagesTest {

    /** The editor must give back what it was given, or a saved draft loses its pictures. */
    @Test
    fun `an image in the text survives the editor`() {
        val state = RichTextState()
        state.setHtml("<p>Look:</p><p><img src=\"cid:pic@plmail\"></p><p>Nice?</p>")

        val html = state.toHtml()

        assertTrue(html.contains("src=\"cid:pic@plmail\""), html)
        assertTrue(html.contains("Look:") && html.contains("Nice?"), html)
    }

    @Test
    fun `a quote's images come with it, by blob id, and only those it shows`() {
        val parts =
            listOf(
                part("shown", inline = true),
                part("unused", inline = true),
                part("file", inline = false),
            )

        val carried = parts.inlineImagesIn("<blockquote><img src=\"cid:shown\"></blockquote>")

        assertEquals(listOf("shown"), carried.map { it.cid })
        assertEquals("b-shown", carried.single().blobId)
        assertTrue(carried.single().isInline)
    }

    /** #199: Apple Mail's files are `inline` with no Content-ID, and a forward must carry them. */
    @Test
    fun `a forward carries every file the body does not show`() {
        val parts =
            listOf(
                part("shown", inline = true),
                part("file", inline = false),
                EmailBodyPart(
                    partId = "apple",
                    blobId = BlobId("b-apple"),
                    type = "application/pdf",
                    name = "scan.pdf",
                    disposition = "inline",
                ),
            )

        val carried = parts.toStagedAttachments("<p><img src=\"cid:shown\"></p>")

        assertEquals(listOf("b-file", "b-apple"), carried.map { it.blobId })
    }

    private fun part(id: String, inline: Boolean) =
        EmailBodyPart(
            partId = id,
            blobId = BlobId("b-$id"),
            type = "image/png",
            name = "$id.png",
            size = 10,
            disposition = if (inline) "inline" else "attachment",
            cid = id,
        )
}
