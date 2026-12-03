package de.plmail.jmap.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** #105 and #106: the user's pin and list choices, read off the Session. */
class PinsCapabilityTest {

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
    fun `the pin choices are read`() {
        val pins =
            session(
                    """{"urn:plmail:params:jmap:pins":{"reminderAt":5,"durationDays":null,""" +
                        """"keepOnMove":true,"pinnedCount":3}}"""
                )
                .pins

        assertEquals(PinsCapability(reminderAt = 5, keepOnMove = true, pinnedCount = 3), pins)
    }

    @Test
    fun `no capability means no pins`() {
        assertNull(session("{}").pins)
    }

    @Test
    fun `conversations unless the server says otherwise`() {
        assertTrue(session("{}").conversationView)
        assertTrue(
            session("""{"urn:plmail:params:jmap:listview":{"conversationView":true}}""")
                .conversationView
        )
        assertFalse(
            session("""{"urn:plmail:params:jmap:listview":{"conversationView":false}}""")
                .conversationView
        )
    }
}
