package de.plmail.core.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** #178: a draft whose From moves to another account loses nothing and leaves nothing behind. */
class DraftMoveTest {

    private val picked =
        StagedAttachment(name = "photo.jpg", type = "image/jpeg", size = 1, uri = "content://p")
    private val uploaded =
        picked.copy(
            name = "scan.pdf",
            type = "application/pdf",
            uri = "content://s",
            blobId = "u-1",
        )
    private val fetched =
        StagedAttachment(name = "invoice.pdf", type = "application/pdf", size = 1, blobId = "u-2")

    private val saved =
        ComposeDraft(
            accountKey = "A",
            identityId = "i1",
            attachments = listOf(picked, uploaded, fetched),
            savedAttachments = listOf(uploaded, fetched),
            emailId = "e1",
        )

    @Test
    fun `every attachment comes along, and those on the server note where their blob is`() {
        val moved = saved.movingTo("B", "i2")

        assertEquals(3, moved.attachments.size)
        assertNull(moved.attachments[0].blobAccountKey, "not uploaded yet: nothing to copy")
        assertEquals("A", moved.attachments[1].blobAccountKey)
        assertEquals("A", moved.attachments[2].blobAccountKey)
        assertEquals(
            listOf(uploaded, fetched).map { it.blobId },
            moved.strandedAttachments.map { it.blobId },
        )
    }

    @Test
    fun `it is saved anew and the old draft is left to clear away`() {
        val moved = saved.movingTo("B", "i2")

        assertNull(moved.emailId)
        assertTrue(moved.savedAttachments.isEmpty())
        assertEquals(listOf(LeftBehindDraft("A", "e1")), moved.leftBehind)
    }

    @Test
    fun `moving back before a save has nothing to copy`() {
        val back = saved.movingTo("B", "i2").movingTo("A", "i1")

        assertTrue(back.strandedAttachments.isEmpty())
        assertEquals(
            listOf(LeftBehindDraft("A", "e1")),
            back.leftBehind,
            "unsaved in B: nothing more left",
        )
    }

    @Test
    fun `moving on keeps where each blob really is`() {
        val twice = saved.movingTo("B", "i2").movingTo("C", "i3")

        assertEquals(listOf("A", "A"), twice.strandedAttachments.map { it.blobAccountKey })
    }

    @Test
    fun `another address of the same account changes nothing else`() {
        val same = saved.movingTo("A", "i9")

        assertEquals("e1", same.emailId)
        assertEquals(saved.attachments, same.attachments)
        assertTrue(same.leftBehind.isEmpty())
    }
}
