package de.plmail.feature.mail.reader

import de.plmail.core.database.AccountEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the reader says about whom a conversation is given to (#255). */
class AssignmentTest {

    @Test
    fun `nothing on an account that is nobody else's`() {
        assertNull(assignmentOf(account(people = null), assigneeId = null))
    }

    @Test
    fun `only those who can answer are offered`() {
        val assignment = assignmentOf(account(), assigneeId = "7")!!

        assertEquals("Ada", assignment.name)
        assertFalse(assignment.isLost)
        assertEquals(listOf("Ada"), assignment.choices.map { it.name })
    }

    @Test
    fun `somebody who only reads sees it and cannot change it`() {
        assertEquals(emptyList(), assignmentOf(account(maySend = false), "7")!!.choices)
        assertNull(assignmentOf(account(maySend = false), assigneeId = null))
    }

    @Test
    fun `one who has left is said to have`() {
        assertTrue(assignmentOf(account(), assigneeId = "99")!!.isLost)
        // Still here, and no longer able to answer.
        assertTrue(assignmentOf(account(), assigneeId = "8")!!.isLost)
    }

    private fun account(
        people: String? =
            """[{"id":"7","name":"Ada","mayBeAssigned":true},{"id":"8","name":"Grace"}]""",
        maySend: Boolean = true,
    ) =
        AccountEntity(
            uid = "a",
            serverId = "s",
            accountId = "1",
            name = "team@example.org",
            peopleJson = people,
            maySend = maySend,
        )
}
