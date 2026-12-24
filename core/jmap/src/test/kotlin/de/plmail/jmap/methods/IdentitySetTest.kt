package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.IdentityId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** #119: what `Identity/set` sends. */
class IdentitySetTest {

    @Test
    fun `a patch carries only what was changed`() {
        val arguments =
            IdentitySet(
                    AccountId("1"),
                    update = mapOf(IdentityId("7") to IdentityPatch(htmlSignature = "<p>D</p>")),
                    destroy = listOf(IdentityId("8")),
                )
                .arguments()

        assertEquals(
            """{"accountId":"1","update":{"7":{"htmlSignature":"<p>D</p>"}},"destroy":["8"]}""",
            arguments.toString(),
        )
        assertTrue(IdentityPatch().isEmpty)
    }

    /** #931: the address's own Always Bcc, nobody, or the account's again. */
    @Test
    fun `a Bcc patch says which of the three it means`() {
        assertEquals(
            """{"bcc":[{"email":"a@b.c"}]}""",
            IdentityPatch(bcc = listOf("a@b.c")).toJson().toString(),
        )
        assertEquals("""{"bcc":[]}""", IdentityPatch(bcc = emptyList()).toJson().toString())
        assertEquals(
            """{"bccInherited":true}""",
            IdentityPatch(bcc = listOf("ignored@b.c"), inheritBcc = true).toJson().toString(),
        )
        assertTrue(!IdentityPatch(bcc = emptyList()).isEmpty)
    }

    /** #264: the default Reply-To, the same three ways and beside a Bcc. */
    @Test
    fun `a Reply-To patch says which of the three it means`() {
        assertEquals(
            """{"bccInherited":true,"replyTo":[{"email":"a@b.c"}]}""",
            IdentityPatch(inheritBcc = true, replyTo = listOf("a@b.c")).toJson().toString(),
        )
        assertEquals("""{"replyTo":[]}""", IdentityPatch(replyTo = emptyList()).toJson().toString())
        assertEquals(
            """{"replyToInherited":true}""",
            IdentityPatch(inheritReplyTo = true).toJson().toString(),
        )
    }

    @Test
    fun `a new address sends its address, name and signature and nothing else`() {
        val created =
            IdentitySet(AccountId("1"), create = mapOf("n" to NewIdentity("a@b.c", "A")))
                .arguments()["create"]!!
                .jsonObject["n"]!!
                .jsonObject

        assertEquals(setOf("email", "name", "htmlSignature"), created.keys)
    }

    @Test
    fun `a refusal is found wherever it is`() {
        val json = Json { ignoreUnknownKeys = true }
        val result =
            IdentitySet(AccountId("1"))
                .decode(
                    json,
                    json
                        .parseToJsonElement(
                            """{"newState":"2","notDestroyed":{"7":{"type":"forbidden","description":"No."}}}"""
                        )
                        .jsonObject,
                )

        assertEquals("No.", result.firstError?.description)
        assertNull(IdentitySetResult().firstError)
    }
}
