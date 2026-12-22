package de.plmail.core.data

import de.plmail.jmap.client.HttpResponse
import de.plmail.jmap.testing.RecordingTransport
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The server's settings, read, searched and written (#234). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UserSettingsRepositoryTest {

    private val after = mutableListOf<Pair<String, JsonElement>>()
    private var stored = "\"Anna\""
    private var setAnswer = """"updated":{"firstName":null},"notUpdated":{}"""

    @Test
    fun `a server that describes no settings says so`() = runTest {
        val settings = repository(session = SESSION.replace(CAPABILITY, "\"urn:x\":{}"))

        settings.refresh()

        assertEquals(SettingsState.Unavailable, settings.state.value)
    }

    @Test
    fun `an unreachable server keeps what was read, and says so where nothing was`() = runTest {
        val settings = repository()
        reachable = false
        settings.refresh()
        assertEquals(SettingsState.Failed, settings.state.value)

        reachable = true
        settings.refresh()
        assertEquals("0.6.0", settings.catalogue().serverVersion)

        reachable = false
        settings.refresh()
        assertIs<SettingsState.Ready>(settings.state.value)
    }

    @Test
    fun `a value the server trimmed is shown as it stored it`() = runTest {
        val settings = repository()
        settings.refresh()
        setAnswer = """"updated":{"firstName":{"value":"Bea"}},"notUpdated":{}"""
        stored = "\"Bea\""

        assertEquals(
            SettingOutcome.Saved,
            settings.set("firstName", JsonPrimitive(" Bea ")),
        )

        assertEquals(JsonPrimitive("Bea"), settings.catalogue().setting("firstName")!!.value)
        assertEquals(listOf<Pair<String, JsonElement>>("firstName" to JsonPrimitive("Bea")), after)
    }

    @Test
    fun `a refused value goes back, with the server's sentence for why`() = runTest {
        val settings = repository()
        settings.refresh()
        setAnswer =
            """"updated":{},"notUpdated":{"firstName":{"type":"invalidProperties",
               "description":"Too long."}}"""

        assertEquals(
            SettingOutcome.Refused("Too long."),
            settings.set("firstName", JsonPrimitive("x")),
        )

        assertEquals(JsonPrimitive("Anna"), settings.catalogue().setting("firstName")!!.value)
        assertTrue(after.isEmpty())
    }

    @Test
    fun `a value that never reached the server goes back too`() = runTest {
        val settings = repository()
        settings.refresh()
        reachable = false

        assertEquals(
            SettingOutcome.Unreachable,
            settings.set("firstName", JsonPrimitive("Bea")),
        )
        assertEquals(JsonPrimitive("Anna"), settings.catalogue().setting("firstName")!!.value)
    }

    @Test
    fun `every word has to be found, whatever its case and accents`() = runTest {
        val settings = repository()
        settings.refresh()
        val catalogue = settings.catalogue()

        fun found(query: String) = catalogue.search(query).map { it.id }

        assertEquals(listOf("undo"), found("UBERALL"))
        assertEquals(listOf("firstName"), found("profil vorname"), "the page's name counts")
        assertEquals(emptyList(), found("vorname senden"))
        assertEquals(emptyList(), found("versteckt"), "a hidden setting is not drawn")
        assertEquals(emptyList(), found("  "))
    }

    private var reachable = true

    private fun UserSettingsRepository.catalogue() =
        assertIs<SettingsState.Ready>(state.value).catalogue

    private suspend fun repository(session: String = SESSION) =
        UserSettingsRepository(
            testClients(
                RecordingTransport { request ->
                    if (!reachable) throw java.io.IOException("offline")
                    val asked = request.body?.decodeToString().orEmpty()
                    val answer =
                        when {
                            request.url.endsWith("/.well-known/jmap") -> session
                            "UserSettings/set" in asked ->
                                """{"sessionState":"s","methodResponses":[["UserSettings/set",
                                   {"state":"b",$setAnswer},"c0"]]}"""
                            else -> catalogue()
                        }
                    HttpResponse(
                        200,
                        mapOf("Content-Type" to "application/json"),
                        answer.encodeToByteArray(),
                    )
                }
            ),
            SettingsEffects { id, value -> after += id to value },
        )

    private fun catalogue() =
        """{"sessionState":"s","methodResponses":[["UserSettings/get",{"state":"a","notFound":[],
           "tree":[{"id":"account","label":"Konto","pages":[{"id":"profile","label":"Profil",
             "visible":true,"cards":[{"id":"names","label":"Name"}]}]}],
           "list":[
            {"id":"firstName","area":"account","page":"profile","card":"names","type":"text",
             "label":"Vorname","keywords":"name","value":$stored},
            {"id":"undo","area":"account","page":"profile","card":"names","type":"boolean",
             "label":"Senden rückgängig","hint":"Gilt überall","value":true},
            {"id":"gone","area":"account","page":"profile","card":"names","type":"boolean",
             "label":"Versteckt","visible":false,"value":true}]},"c0"]]}"""

    private companion object {
        const val CAPABILITY =
            """"urn:ietf:params:jmap:usersettings":{"types":[],"serverVersion":"0.6.0"}"""
        const val SESSION =
            """{"username":"me","apiUrl":"$TEST_SERVER/jmap/api","downloadUrl":"$TEST_SERVER/d",
               "uploadUrl":"$TEST_SERVER/u","state":"s","accounts":{},"primaryAccounts":{},
               "capabilities":{"urn:ietf:params:jmap:core":{},$CAPABILITY}}"""
    }
}
