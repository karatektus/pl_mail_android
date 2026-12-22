package de.plmail.feature.mail.reader

import de.plmail.core.database.EmailEntity
import kotlin.test.Test
import kotlin.test.assertEquals

/** The server summarises from two mails up, and an unfinished reply is not a mail (#250). */
class SummarisableTest {

    @Test
    fun `a mail and a draft count as one`() {
        assertEquals(1, summarisable(listOf(email("1"), email("2", isDraft = true))))
    }

    @Test
    fun `two mails and a draft count as two`() {
        val messages = listOf(email("1"), email("2"), email("3", isDraft = true))

        assertEquals(2, summarisable(messages))
    }

    private fun email(id: String, isDraft: Boolean = false) =
        EmailEntity(uid = id, accountKey = "a", emailId = id, threadId = "t", isDraft = isDraft)
}
