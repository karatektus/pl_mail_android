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

    @Test
    fun `a connection from before attach-from is offered for saving only`() {
        val old = json.decodeFromString(Integration.serializer(), """{"id":"1","name":"Cloud"}""")

        assertTrue(old.canUpload)
        assertFalse(old.canAttach)
    }

    @Test
    fun `browse names the folder and page only when there is one`() {
        val root = IntegrationBrowse("7").arguments()
        val deeper = IntegrationBrowse("7", folderId = "/Scans", cursor = "c2").arguments()

        assertEquals("7", root["integrationId"]!!.jsonPrimitive.content)
        assertFalse("folderId" in root)
        assertFalse("cursor" in root)
        assertEquals("/Scans", deeper["folderId"]!!.jsonPrimitive.content)
        assertEquals("c2", deeper["cursor"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a folder and a fetch decode`() {
        val page =
            IntegrationBrowse("7")
                .decode(
                    json,
                    json
                        .parseToJsonElement(
                            """{"integrationId":"7","folderId":null,"canSearch":true,
                            "entries":[{"id":"/Scans","name":"Scans","kind":"folder","isFolder":true,
                            "size":null,"type":null,"modifiedAt":null},
                            {"id":"/a.pdf","name":"a.pdf","kind":"file","isFolder":false,
                            "size":12,"type":"application/pdf","modifiedAt":"2026-12-04T10:00:00+01:00"}],
                            "breadcrumb":[],"shortcuts":[],"nextCursor":"n"}"""
                        )
                        .jsonObject,
                )

        assertEquals(listOf(true, false), page.entries.map { it.isFolder })
        assertEquals(12L, page.entries[1].size)
        assertEquals("n", page.nextCursor)

        val fetched =
            IntegrationFetch(AccountId("a1"), "7", listOf("/a.pdf", "/b"))
                .decode(
                    json,
                    json
                        .parseToJsonElement(
                            """{"accountId":"a1","integrationId":"7",
                            "created":{"/a.pdf":{"blobId":"u-5","type":"application/pdf","size":12,"name":"a.pdf"}},
                            "notCreated":{"/b":{"type":"tooLarge","description":"Too big"}}}"""
                        )
                        .jsonObject,
                )

        assertEquals("u-5", fetched.created["/a.pdf"]?.blobId)
        assertEquals("tooLarge", fetched.notCreated["/b"]?.type)
    }

    @Test
    fun `fetch names the account and the files`() {
        val arguments = IntegrationFetch(AccountId("a1"), "7", listOf("/a.pdf")).arguments()

        assertEquals("a1", arguments["accountId"]!!.jsonPrimitive.content)
        assertEquals(
            listOf("/a.pdf"),
            arguments["fileIds"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun `previews, a photo library and its date bar decode (#182)`() {
        val photos =
            json.decodeFromString(
                Integration.serializer(),
                """{"id":"3","name":"Photos","canAttach":true,"canThumbnail":true,"isMediaLibrary":true}""",
            )

        assertTrue(photos.canThumbnail)
        assertTrue(photos.isMediaLibrary)

        val page =
            IntegrationBrowse("3")
                .decode(
                    json,
                    json
                        .parseToJsonElement(
                            """{"entries":[{"id":"person:p1","name":"Ann","kind":"person","isFolder":true}],
                            "buckets":[{"cursor":"2026-11-01|1","label":"2026","count":40,"title":"November 2026"}]}"""
                        )
                        .jsonObject,
                )

        assertTrue(page.entries.single().isPerson)
        assertEquals(
            TimelineBucket("2026-11-01|1", "2026", 40, "November 2026"),
            page.buckets.single(),
        )
    }

    @Test
    fun `a server from before previews offers none`() {
        val old = json.decodeFromString(Integration.serializer(), """{"id":"3","name":"Photos"}""")
        val page = IntegrationBrowse("3").decode(json, json.parseToJsonElement("{}").jsonObject)

        assertFalse(old.canThumbnail)
        assertFalse(old.isMediaLibrary)
        assertTrue(page.buckets.isEmpty())
    }

    @Test
    fun `a search is sent only when there is one`() {
        assertFalse("query" in IntegrationBrowse("3").arguments())
        assertEquals(
            "beach",
            IntegrationBrowse("3", query = "beach").arguments()["query"]!!.jsonPrimitive.content,
        )
    }
}
