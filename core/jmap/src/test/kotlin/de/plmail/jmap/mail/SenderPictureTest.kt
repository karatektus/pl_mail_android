package de.plmail.jmap.mail

import de.plmail.jmap.Fixture
import de.plmail.jmap.methods.EmailGet
import de.plmail.jmap.methods.EmailGetResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `senderPicture` (pl_mail#639): a server path, or nothing. */
class SenderPictureTest {

    private fun decode(email: String): Email =
        Fixture.json
            .decodeFromString<EmailGetResult>(
                """{"accountId":"1","state":"7","list":[$email],"notFound":[]}"""
            )
            .list
            .single()

    @Test
    fun `the path arrives as the server wrote it`() {
        assertEquals(
            "/jmap/sender-picture/c1-4ef8f40d49c1",
            decode("""{"id":"42","senderPicture":"/jmap/sender-picture/c1-4ef8f40d49c1"}""")
                .senderPicture,
        )
    }

    @Test
    fun `null and absent both mean no picture`() {
        assertNull(decode("""{"id":"42","senderPicture":null}""").senderPicture)
        assertNull(decode("""{"id":"42"}""").senderPicture)
    }

    @Test
    fun `the list and the reader ask for it by name`() {
        // The server leaves it out unless it is named.
        assertTrue("senderPicture" in EmailGet.LIST_ROW_PROPERTIES)
        assertTrue("senderPicture" in EmailGet.READER_PROPERTIES)
    }
}
