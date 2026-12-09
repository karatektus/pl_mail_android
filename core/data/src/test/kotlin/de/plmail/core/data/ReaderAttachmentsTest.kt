package de.plmail.core.data

import de.plmail.core.database.AttachmentEntity
import de.plmail.core.database.EmailBodyEntity
import de.plmail.core.database.PlMailDatabase
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #199: the files listed beneath a message the phone already holds.
 *
 * The message as it was cached before the server's repair (pl_mail#754): Apple Mail's PDF still
 * marked `inline`, with no Content-ID. That repair moves no JMAP state, so the phone never hears of
 * it, and the list has to come out right from what is cached.
 */
@RunWith(RobolectricTestRunner::class)
// sdk = 36 for the reason FeedProjectionTest gives.
@Config(sdk = [36])
class ReaderAttachmentsTest {

    private lateinit var database: PlMailDatabase

    @Before
    fun open() {
        database = inMemoryDatabase()
    }

    @After
    fun close() {
        database.close()
    }

    @Test
    fun `only the parts the body shows are left out of the list`() = runTest {
        database
            .emails()
            .upsertBody(EmailBodyEntity(uid = "e1", htmlBody = "<p><img src=\"cid:logo@x\"></p>"))
        database
            .emails()
            .upsertAttachments(
                listOf(
                    part("logo", type = "image/png", cid = "logo@x", inline = true),
                    part("scan", type = "application/pdf", inline = true),
                    part("photo", type = "image/jpeg", cid = "unused@x", inline = true),
                    part("invite", type = "text/calendar", inline = true),
                    part("notes", type = "text/plain", inline = false),
                )
            )

        val listed = MailRepository(database).attachments("e1")

        assertEquals(listOf("notes", "photo", "scan"), listed.map { it.partId }.sorted())
    }

    @Test
    fun `a message without html lists every file but an invite`() = runTest {
        database.emails().upsertBody(EmailBodyEntity(uid = "e1", textBody = "See attached."))
        database
            .emails()
            .upsertAttachments(
                listOf(
                    part("scan", type = "application/pdf", inline = true),
                    part("image", type = "image/png", cid = "image001", inline = true),
                )
            )

        val listed = MailRepository(database).attachments("e1")

        assertEquals(listOf("image", "scan"), listed.map { it.partId }.sorted())
    }

    private fun part(id: String, type: String, cid: String? = null, inline: Boolean) =
        AttachmentEntity(
            uid = "e1/$id",
            emailUid = "e1",
            accountKey = testAccountKey,
            partId = id,
            blobId = "b-$id",
            name = id,
            type = type,
            cid = cid,
            isInline = inline,
        )
}
