package de.plmail.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import de.plmail.core.database.CollectionStateDao
import de.plmail.core.database.PlMailDatabase
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Updating from v0.4.1 keeps the cache.
 *
 * Every schema bump up to that release dropped the database, and with it every downloaded body: to
 * somebody updating the app, their mail reloading from nothing. This builds a version 11 database
 * from its exported schema, as v0.4.1 left it on a phone, and opens it the way the app does.
 */
@RunWith(RobolectricTestRunner::class)
// sdk = 36 for the reason FeedProjectionTest gives.
@Config(sdk = [36])
class DatabaseUpgradeTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var opened: PlMailDatabase? = null

    @After
    fun close() {
        opened?.close()
        context.deleteDatabase(PlMailDatabase.NAME)
    }

    @Test
    fun `the bodies already downloaded survive the update`() = runTest {
        seed(version = 11) {
            execSQL("INSERT INTO email_bodies (uid, textBody, fetchedAt) VALUES ('e1', 'Hello', 1)")
        }

        val database = PlMailDatabase.create(context).also { opened = it }

        val body = database.emails().body("e1")
        assertEquals("Hello", body?.textBody)
        assertEquals(false, body?.hasReplyHeaders)
    }

    /** The new counts are wrong at their defaults, so the lists are paged again to rewrite them. */
    @Test
    fun `every account is paged again after the update`() = runTest {
        seed(version = 11) {
            execSQL(
                """
                INSERT INTO accounts (uid, serverId, accountId, name, isPersonal, isReadOnly,
                  sortIndex, wantsInboxTabs, emailState, threadState)
                VALUES ('a1', 's', '13', 'Me', 1, 0, 0, 0, 'e5', 't5')
                """
            )
        }

        val database = PlMailDatabase.create(context).also { opened = it }

        val account = database.accounts().byUid("a1")
        assertEquals("Me", account?.name)
        assertNull(account?.emailState)
        assertNull(account?.threadState)
    }

    /**
     * The current schema, as exported, is the one compiled.
     *
     * Room stores the schema's hash and refuses a database whose hash is not its own, so opening
     * the export proves the two agree. An entity changed without its export being written again
     * would otherwise be found the day somebody migrates from it, against a schema that was never
     * true.
     */
    /** Version 13 adds the unified inboxes (pl_mail#265) and keeps everything else. */
    @Test
    fun `the unified inboxes arrive with the account kept`() = runTest {
        seed(version = 12) {
            execSQL(
                """
                INSERT INTO accounts (uid, serverId, accountId, name, isPersonal, isReadOnly,
                  sortIndex, wantsInboxTabs, emailState, threadState)
                VALUES ('a1', 's', '13', 'Me', 1, 0, 0, 0, 'e5', 't5')
                """
            )
        }

        val database = PlMailDatabase.create(context).also { opened = it }

        // The cursors are cleared on the way, by the step to 14, not by this one.
        assertEquals("Me", database.accounts().byUid("a1")?.name)
        assertEquals(emptyList(), database.unifiedInboxes().forServer("s"))
    }

    /** Version 14 adds the sender pictures (#118) and pages the lists again to fill them in. */
    @Test
    fun `the lists are paged again for the sender pictures`() = runTest {
        seed(version = 13) {
            execSQL(
                """
                INSERT INTO accounts (uid, serverId, accountId, name, isPersonal, isReadOnly,
                  sortIndex, wantsInboxTabs, emailState, threadState)
                VALUES ('a1', 's', '13', 'Me', 1, 0, 0, 0, 'e5', 't5')
                """
            )
            execSQL("INSERT INTO email_bodies (uid, textBody, fetchedAt) VALUES ('e1', 'Hello', 1)")
        }

        val database = PlMailDatabase.create(context).also { opened = it }

        val account = database.accounts().byUid("a1")
        assertNull(account?.emailState)
        assertNull(account?.threadState)
        assertEquals("Hello", database.emails().body("e1")?.textBody)
    }

    /**
     * Version 15 adds the accounts' own colours (#132): null until the Session is next read. That
     * step leaves the cursors alone, because no list row depends on the colour; an update from here
     * still pages again, for the reactions of version 25.
     */
    @Test
    fun `the account colours arrive empty`() = runTest {
        seed(version = 14) {
            execSQL(
                """
                INSERT INTO accounts (uid, serverId, accountId, name, isPersonal, isReadOnly,
                  sortIndex, wantsInboxTabs, emailState, threadState)
                VALUES ('a1', 's', '13', 'Me', 1, 0, 0, 0, 'e5', 't5')
                """
            )
        }

        val database = PlMailDatabase.create(context).also { opened = it }

        val account = database.accounts().byUid("a1")
        assertNull(account?.color)
        assertNull(account?.darkColor)
    }

    /**
     * #158: the calendar and task cursors move to a table of their own, which starts empty, and the
     * calendars and tasks are read in full once.
     */
    @Test
    fun `the collection cursors start empty`() = runTest {
        seed(version = 19) {
            execSQL(
                """
                INSERT INTO accounts (uid, serverId, accountId, name, isPersonal, isReadOnly,
                  sortIndex, wantsInboxTabs, emailState, calendarState)
                VALUES ('a1', 's', '13', 'Me', 1, 0, 0, 0, 'e5', 'c5')
                """
            )
        }

        val database = PlMailDatabase.create(context).also { opened = it }

        assertNull(database.collectionStates().get("a1", CollectionStateDao.CALENDAR))
    }

    /**
     * Version 25 keeps Gmail's reactions (#237). The columns arrive empty, so the lists are paged
     * again: a reaction already on the phone would otherwise stay a message of its own.
     */
    @Test
    fun `the lists are paged again for the reactions`() = runTest {
        seed(version = 24) {
            execSQL(
                """
                INSERT INTO accounts (uid, serverId, accountId, name, isPersonal, isReadOnly,
                  sortIndex, wantsInboxTabs, emailState, threadState)
                VALUES ('a1', 's', '13', 'Me', 1, 0, 0, 0, 'e5', 't5')
                """
            )
            execSQL(
                """
                INSERT INTO emails (uid, accountKey, emailId, preview, size, isSeen, isFlagged,
                  isDraft, isAnswered, hasAttachment, mailboxIds, isEncrypted, decryptedOnServer)
                VALUES ('e1', 'a1', '9', '', 0, 0, 0, 0, 0, 0, '', 0, 0)
                """
            )
        }

        val database = PlMailDatabase.create(context).also { opened = it }

        assertNull(database.accounts().byUid("a1")?.emailState)
        val email = database.emails().byUid("e1")
        assertNull(email?.reactionsJson)
        assertEquals(false, email?.canReact)
    }

    /**
     * Version 26 marks the conversations holding a draft (#248). The column arrives false, so the
     * lists are paged again: a conversation already holding a draft would otherwise not say so
     * until it next changed.
     */
    @Test
    fun `the lists are paged again for the drafts`() = runTest {
        seed(version = 25) {
            execSQL(
                """
                INSERT INTO accounts (uid, serverId, accountId, name, isPersonal, isReadOnly,
                  sortIndex, wantsInboxTabs, emailState, threadState)
                VALUES ('a1', 's', '13', 'Me', 1, 0, 0, 0, 'e5', 't5')
                """
            )
        }

        val database = PlMailDatabase.create(context).also { opened = it }

        val account = database.accounts().byUid("a1")
        assertNull(account?.emailState)
        assertNull(account?.threadState)
    }

    @Test
    fun `the exported schema is the one compiled`() = runTest {
        seed(version = CURRENT) {}

        val database = PlMailDatabase.create(context).also { opened = it }

        assertEquals(emptyList(), database.accounts().all())
    }

    /** A version from before migrations were written is dropped and rebuilt, not fatal. */
    @Test
    fun `a database from before migrations is rebuilt`() = runTest {
        seed(version = 10) {
            execSQL(
                """
                INSERT INTO accounts (uid, serverId, accountId, name, isPersonal, isReadOnly,
                  sortIndex, wantsInboxTabs) VALUES ('a1', 's', '13', 'Me', 1, 0, 0, 0)
                """
            )
        }

        val database = PlMailDatabase.create(context).also { opened = it }

        assertEquals(emptyList(), database.accounts().all())
    }

    /** A development build's newer database, met by an older one: rebuilt, not a crash loop. */
    @Test
    fun `a newer database is rebuilt`() = runTest {
        seed(version = CURRENT) { version = CURRENT + 1 }

        val database = PlMailDatabase.create(context).also { opened = it }

        assertEquals(emptyList(), database.accounts().all())
    }

    /** The database a build compiled against [version] would have left. */
    private fun seed(version: Int, rows: SQLiteDatabase.() -> Unit) {
        val schema =
            Json.parseToJsonElement(File(SCHEMAS, "$version.json").readText())
                .jsonObject
                .getValue("database")
        val path = context.getDatabasePath(PlMailDatabase.NAME).apply { parentFile?.mkdirs() }

        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            schema.jsonObject.getValue("entities").jsonArray.forEach { entity ->
                val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                fun sql(statement: String) = statement.replace("\${TABLE_NAME}", table)

                db.execSQL(sql(entity.jsonObject.getValue("createSql").jsonPrimitive.content))
                entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                    db.execSQL(sql(index.jsonObject.getValue("createSql").jsonPrimitive.content))
                }
            }
            schema.jsonObject.getValue("setupQueries").jsonArray.forEach {
                db.execSQL(it.jsonPrimitive.content)
            }
            db.version = version
            db.rows()
        }
    }

    private companion object {
        /** The exported schemas, from this module's directory, where the test runs. */
        val SCHEMAS = File("../database/schemas/de.plmail.core.database.PlMailDatabase")

        /** The version the app opens at, which `PlMailDatabase` declares. */
        const val CURRENT = 27
    }
}
