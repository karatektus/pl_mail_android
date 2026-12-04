package de.plmail.jmap.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** #182: where a connection's previews are, read off the Session. */
class IntegrationsCapabilityTest {

    private fun session(capabilities: String): Session =
        Session(
            capabilities =
                Json.parseToJsonElement(capabilities).jsonObject.mapValues {
                    it.value as JsonObject
                },
            apiUrl = "https://example.test/jmap/api",
            downloadUrl = "https://example.test/jmap/download",
            uploadUrl = "https://example.test/jmap/upload",
        )

    @Test
    fun `the preview template is read`() {
        val session =
            session(
                """{"urn:plmail:params:jmap:integrations":{"thumbnailUrl":""" +
                    """"https://example.test/jmap/integrations/{integrationId}/thumbnail?file={fileId}"}}"""
            )

        assertTrue(session.hasIntegrations)
        assertEquals(
            "https://example.test/jmap/integrations/{integrationId}/thumbnail?file={fileId}",
            session.integrationThumbnailUrl,
        )
    }

    @Test
    fun `a server from before previews has none`() {
        val session = session("""{"urn:plmail:params:jmap:integrations":{}}""")

        assertTrue(session.hasIntegrations)
        assertNull(session.integrationThumbnailUrl)
    }
}
