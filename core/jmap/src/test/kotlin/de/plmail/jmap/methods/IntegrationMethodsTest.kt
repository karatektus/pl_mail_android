package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** #24: which connections an attachment is offered to, and what `Integration/upload` sends. */
class IntegrationMethodsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a document store takes anything`() {
        val store = Integration(id = "1", name = "Archive")

        assertTrue(store.accepts("application/pdf"))
        assertTrue(store.accepts(null))
    }

    @Test
    fun `a photo library takes only pictures and video`() {
        val photos =
            Integration(id = "2", name = "Photos", acceptedTypes = listOf("image/*", "video/*"))

        assertTrue(photos.accepts("image/jpeg"))
        assertTrue(photos.accepts("Video/MP4; codecs=avc1"))
        assertFalse(photos.accepts("application/pdf"))
        assertFalse(photos.accepts(null))
    }

    @Test
    fun `upload names the account, the connection and the attachments`() {
        val arguments = IntegrationUpload(AccountId("a1"), "7", listOf("p-12", "p-13")).arguments()

        assertEquals("a1", arguments["accountId"]!!.jsonPrimitive.content)
        assertEquals("7", arguments["integrationId"]!!.jsonPrimitive.content)
        assertEquals(
            listOf("p-12", "p-13"),
            arguments["blobIds"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        assertFalse("destination" in arguments, "absent is the connection's default")
        assertEquals(
            "/Mail",
            IntegrationUpload(AccountId("a1"), "7", listOf("p-12"), "/Mail")
                .arguments()["destination"]!!
                .jsonPrimitive
                .content,
        )
    }

    @Test
    fun `the list and the outcome decode`() {
        val list =
            IntegrationGet()
                .decode(
                    json,
                    json
                        .parseToJsonElement(
                            """{"state":"s","list":[{"id":"2","name":"Photos","provider":"immich",
                            "providerName":"Immich","destinationKind":"album",
                            "acceptedTypes":["image/*","video/*"],"defaultDestination":null,
                            "lastDestination":"x","isHealthy":true,"lastError":null}]}"""
                        )
                        .jsonObject,
                )
                .list
                .single()

        assertEquals("album", list.destinationKind)
        assertNull(list.defaultDestination)

        val outcome =
            IntegrationUpload(AccountId("a1"), "2", listOf("p-1", "p-2"))
                .decode(
                    json,
                    json
                        .parseToJsonElement(
                            """{"accountId":"a1","integrationId":"2","uploaded":["p-1"],
                            "notUploaded":{"p-2":{"type":"serverFail","description":"Quota exceeded"}}}"""
                        )
                        .jsonObject,
                )

        assertEquals(listOf("p-1"), outcome.uploaded)
        assertEquals("Quota exceeded", outcome.notUploaded["p-2"]?.description)
    }
}
