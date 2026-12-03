package de.plmail.jmap.calendar

import de.plmail.jmap.Fixture
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.CalendarsCapability
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject

/**
 * How the session announces calendars.
 *
 * Captured from a two-account login, which is the shape that matters: only one of the two accounts
 * serves calendars, and the difference is invisible from the session's top level. Captured under
 * plMail's old vendor URN and renamed to the draft's (pl_mail#879).
 */
class CalendarsCapabilityTest {

    private val session = Fixture.decode<Session>("session-calendars.json")

    @Test
    fun `the draft's URN is advertised at the session level`() {
        assertTrue(session.supportsCalendars)
        assertTrue(Capability.CALENDARS in session.capabilities)
        assertFalse(
            Fixture.decode<Session>("session.json").supportsCalendars,
            "an instance without the extension must degrade rather than fail",
        )
    }

    @Test
    fun `the calendar account is read from its own primaryAccounts key`() {
        // It equals the mail primary on this server, which is exactly what would
        // let a client reusing primaryMailAccount go unnoticed until an instance
        // disagreed.
        assertEquals(AccountId("1"), session.primaryCalendarAccount)
        assertEquals(session.primaryMailAccount, session.primaryCalendarAccount)
        assertEquals("1", session.primaryAccounts[Capability.CALENDARS])
    }

    @Test
    fun `only one account of the two carries the calendar capability`() {
        // The second connected mailbox has no calendars entry at all. Fanning a
        // calendar request over every account the way the unified inbox fans out
        // Email/query answers accountNotSupportedByMethod on all but one.
        assertNotNull(session.calendars(AccountId("1")))
        assertNull(session.calendars(AccountId("2")))
        assertEquals(listOf(AccountId("1"), AccountId("2")), session.accountIds)
    }

    @Test
    fun `an older server's calendars are read from its one calendar account`() {
        assertEquals(listOf(AccountId("1")), session.calendarAccounts)
    }

    /**
     * pl_mail#923: each calendar under the account that owns it. A mail account without calendars
     * declares none, a connection's account and `local` do, and `local` is primary. Shaped after
     * that server's `SessionBuilder`, trimmed to the keys this reads.
     */
    @Test
    fun `calendars, tasks and cards are read from every account that declares them`() {
        val owners =
            Fixture.json.decodeFromString<Session>(
                """
                {
                  "capabilities": {"urn:ietf:params:jmap:core": {}, "${Capability.CALENDARS}": {},
                                   "${Capability.TASKS}": {}, "${Capability.IETF_CONTACTS}": {}},
                  "accounts": {
                    "1": {"name": "a@example.test", "accountCapabilities": {"urn:ietf:params:jmap:mail": {}}},
                    "2": {"name": "b@example.test", "accountCapabilities": {"${Capability.CALENDARS}": {}}},
                    "c4": {"name": "CalDAV", "accountCapabilities": {"${Capability.CALENDARS}": {},
                           "${Capability.IETF_CONTACTS}": {}}},
                    "local": {"name": "plMail", "accountCapabilities": {"${Capability.CALENDARS}": {},
                              "${Capability.TASKS}": {}, "${Capability.IETF_CONTACTS}": {}}}
                  },
                  "primaryAccounts": {"urn:ietf:params:jmap:mail": "1", "${Capability.CALENDARS}": "local",
                                      "${Capability.TASKS}": "local", "${Capability.IETF_CONTACTS}": "local"},
                  "username": "a@example.test", "apiUrl": "https://x.test/jmap/api",
                  "downloadUrl": "https://x.test/jmap/download", "uploadUrl": "https://x.test/jmap/upload"
                }
                """
            )

        assertEquals(
            listOf(AccountId("local"), AccountId("2"), AccountId("c4")),
            owners.calendarAccounts,
            "the primary first, then every other account declaring calendars",
        )
        assertEquals(listOf(AccountId("local")), owners.tasksAccounts)
        assertEquals(listOf(AccountId("local"), AccountId("c4")), owners.contactCardsAccounts)
    }

    @Test
    fun `the get limit is core's, since the draft gives none of its own`() {
        val calendars = session.calendars(AccountId("1"))!!

        assertEquals(500, calendars.maxEventsInGet)
        assertEquals(500, session.core.maxObjectsInGet)
        assertEquals(500, calendars.maxEventsInSet)
    }

    @Test
    fun `no client may create a calendar`() {
        assertFalse(session.calendars(AccountId("1"))!!.mayCreateCalendar)
    }

    @Test
    fun `the materialised horizon is carried as two opaque strings`() {
        // PHP relative-date expressions, not ISO 8601 durations. Nothing in the
        // client may parse them; they exist so a query outside the window can be
        // explained rather than looking like an empty month.
        val horizon = session.calendars(AccountId("1"))!!.materialisedHorizon

        assertEquals("-1 year", horizon.past)
        assertEquals("+2 years", horizon.future)
    }

    @Test
    fun `a capability object missing its limits falls back rather than failing to parse`() {
        // The mail capability already publishes `null` for two of its own limits,
        // so a calendar instance omitting one is the ordinary kind of surprise
        // rather than an exotic one.
        val bare = CalendarsCapability.from(JsonObject(emptyMap()), session.core)

        assertEquals(500, bare.maxEventsInGet)
        assertEquals(500, bare.maxEventsInSet)
        assertEquals("", bare.materialisedHorizon.future)
    }
}
