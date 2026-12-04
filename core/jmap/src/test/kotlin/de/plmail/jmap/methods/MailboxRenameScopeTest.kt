package de.plmail.jmap.methods

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.serialization.json.jsonPrimitive

/** #108: a rename from under an account says so, and an ordinary one does not. */
class MailboxRenameScopeTest {

    @Test
    fun `a rename under an account carries the account scope`() {
        val patch = MailboxPatch.build {
            rename("Trips")
            onThisAccountOnly()
        }

        assertEquals("account", patch.toJson()["plmail:renameScope"]!!.jsonPrimitive.content)
        assertEquals("Trips", patch.toJson()["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an ordinary rename renames the label everywhere`() {
        assertFalse("plmail:renameScope" in MailboxPatch.build { rename("Trips") }.toJson())
    }
}
