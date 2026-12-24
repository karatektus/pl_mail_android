package de.plmail.core.data

import de.plmail.core.datastore.ServerPreferences
import de.plmail.core.datastore.ServerPreferencesStore
import de.plmail.jmap.client.HttpResponse
import de.plmail.jmap.testing.RecordingTransport
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The settings the app acts on (#257): read from the two places the server has them, and kept. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ServerPreferencesTest {

    private val store = ServerPreferencesStore(InMemoryPreferences())

    @Test
    fun `both reads end up in one`() = runTest {
        val transport = serving(CAPABILITIES)

        ServerPreferencesRepository(testClients(transport), store).refresh()

        val read = store.prefs.first()
        // An explicit null is "never", and has to come back off the disk as that.
        assertNull(read.markReadAfter)
        assertFalse(read.forwardQuoteFolded)
        assertEquals("next", read.autoAdvance)
        assertEquals("12", read.clock)
        assertEquals(setOf("spam", "trash"), read.foldersBehindMore)
        assertTrue(read.list.tabUnreadCount)
        assertEquals("chips", read.list.attachments)
        assertFalse(read.list.messageCount)
    }

    /** Before v0.6.0 the described settings do not exist, and asking for them would be refused. */
    @Test
    fun `an older server is asked for what it has`() = runTest {
        val transport = serving(""""urn:plmail:params:jmap:preferences":{}""")

        ServerPreferencesRepository(testClients(transport), store).refresh()

        assertTrue(transport.requests.none { "UserSettings/get" in it.body.text() })
        assertEquals(emptySet(), store.prefs.first().foldersBehindMore)
        assertNull(store.prefs.first().markReadAfter)
    }

    /** A half that fails must not put the other half's settings back to nothing. */
    @Test
    fun `a failure keeps what was read last`() = runTest {
        val before = ServerPreferences(clock = "24", foldersBehindMore = setOf("archive"))
        store.set(before)

        ServerPreferencesRepository(
                testClients(serving(CAPABILITIES, settings = """["error",{"type":"x"},"c0"]""")),
                store,
            )
            .refresh()

        assertEquals(before, store.prefs.first())
    }

    @Test
    fun `nothing read yet is what the app always did`() = runTest {
        assertEquals(ServerPreferences(), store.prefs.first())
        assertEquals(0, ServerPreferences().markReadAfter)
        assertTrue(ServerPreferences().forwardQuoteFolded)
    }

    private fun ByteArray?.text(): String = this?.decodeToString().orEmpty()

    private fun serving(capabilities: String, settings: String = SETTINGS) =
        RecordingTransport { request ->
            val body =
                when {
                    request.url.endsWith("/.well-known/jmap") ->
                        """{"capabilities":{"urn:ietf:params:jmap:core":{},$capabilities},
                            "accounts":{"$TEST_ACCOUNT_ID":{"name":"someone@example.com"}},
                            "username":"someone@example.com","apiUrl":"$TEST_SERVER/jmap/api",
                            "downloadUrl":"$TEST_SERVER/d","uploadUrl":"$TEST_SERVER/u"}"""
                    "UserSettings/get" in request.body.text() -> answer(settings)
                    else -> answer(PREFERENCES)
                }

            HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
        }

    private fun answer(response: String) = """{"sessionState":"s","methodResponses":[$response]}"""

    private companion object {
        const val CAPABILITIES =
            """"urn:plmail:params:jmap:preferences":{},
               "urn:ietf:params:jmap:usersettings":{"serverVersion":"0.6.0"}"""

        const val PREFERENCES =
            """["Preferences/get",{"state":"s","list":[{"id":"singleton","markReadAfter":null,
               "forwardQuoteFolded":false,"messageList":{"tabUnreadCount":true,
               "attachments":"chips","messageCount":false}}]},"c0"]"""

        const val SETTINGS =
            """["UserSettings/get",{"state":"s","notFound":[],"list":[
               {"id":"autoAdvance","value":"next"},{"id":"clock","value":"12"},
               {"id":"sidebarMore.spam","value":true},{"id":"sidebarMore.trash","value":true},
               {"id":"sidebarMore.archive","value":false}]},"c0"]"""
    }
}
