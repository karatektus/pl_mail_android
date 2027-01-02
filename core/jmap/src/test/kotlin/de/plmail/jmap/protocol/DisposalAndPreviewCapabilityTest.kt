package de.plmail.jmap.protocol

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** #257, #285: Delete forever, relevance and previews, each only where the server says so. */
class DisposalAndPreviewCapabilityTest {

    private fun session(capabilities: String, mail: String = "{}"): Session =
        Session(
            capabilities =
                Json.parseToJsonElement(capabilities).jsonObject.mapValues {
                    it.value as JsonObject
                },
            accounts =
                mapOf(
                    "7" to
                        Json.decodeFromString(
                            Account.serializer(),
                            """{"name":"me","accountCapabilities":{"urn:ietf:params:jmap:mail":$mail}}""",
                        )
                ),
            apiUrl = "https://example.test/jmap/api",
            downloadUrl = "https://example.test/jmap/download",
            uploadUrl = "https://example.test/jmap/upload",
        )

    @Test
    fun `delete forever only with the switch on`() {
        assertFalse(session("{}").mayDeleteForever)
        assertFalse(
            session("""{"urn:plmail:params:jmap:disposal":{"deleteNow":false}}""").mayDeleteForever
        )
        assertTrue(
            session("""{"urn:plmail:params:jmap:disposal":{"deleteNow":true}}""").mayDeleteForever
        )
    }

    @Test
    fun `relevance only where the account lists it`() {
        assertFalse(
            session("{}", """{"emailQuerySortOptions":["receivedAt"]}""")
                .sortsByRelevance(AccountId("7"))
        )
        assertTrue(
            session("{}", """{"emailQuerySortOptions":["receivedAt","relevance"]}""")
                .sortsByRelevance(AccountId("7"))
        )
    }

    @Test
    fun `previews only with the capability`() {
        assertFalse(session("{}").previewsAttachments)
        assertTrue(
            session("""{"urn:plmail:params:jmap:attachmentpreview":{"grantLifetime":1800}}""")
                .previewsAttachments
        )
    }
}
