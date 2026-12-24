package de.plmail.core.data

import de.plmail.core.database.AttachmentEntity
import de.plmail.core.database.EmailEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The files a tap on a list row's attachment chips shows. */
@RunWith(RobolectricTestRunner::class)
// sdk = 36 for the reason FeedProjectionTest gives.
@Config(sdk = [36])
class RowAttachmentsTest {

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
    fun `every chip has its file, in the chips' order`() = runTest {
        seed()

        val files = MailRepository(database).rowAttachments(testAccountKey, "t1")

        assertEquals(listOf("first.pdf", "a.pdf", "b.pdf", null), files.map { it.name })
        assertEquals(
            database.emails().attachmentNames(testAccountKey, "t1"),
            files.mapNotNull { it.name },
        )
    }

    @Test
    fun `a row that is one email has only that email's files`() = runTest {
        seed()

        val files = MailRepository(database).rowAttachments(testAccountKey, "t1", emailId = "1")

        assertEquals(listOf<String?>("first.pdf"), files.map { it.name })
    }

    private suspend fun seed() {
        database
            .emails()
            .upsert(listOf(email("2", "t1"), email("1", "t1"), email("3", "elsewhere")))
        database
            .emails()
            .upsertAttachments(
                listOf(
                    file("2", "3", null),
                    file("2", "2", "b.pdf"),
                    file("2", "1", "a.pdf"),
                    file("2", "4", "logo.png", inline = true),
                    file("1", "1", "first.pdf"),
                    file("3", "1", "other.pdf"),
                )
            )
    }

    private fun email(id: String, thread: String) =
        EmailEntity(
            uid = StoreKey.objectKey(testAccountKey, id),
            accountKey = testAccountKey,
            emailId = id,
            threadId = thread,
            receivedAt = id.toLong(),
        )

    private fun file(email: String, part: String, name: String?, inline: Boolean = false) =
        AttachmentEntity(
            uid = "$email/$part",
            emailUid = StoreKey.objectKey(testAccountKey, email),
            accountKey = testAccountKey,
            partId = part,
            blobId = "b-$email-$part",
            name = name,
            isInline = inline,
        )
}
