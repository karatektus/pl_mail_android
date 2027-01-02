package de.plmail.core.database

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The local cache.
 *
 * **Migrated from version 11 on.** Up to version 11, the one v0.4.1 shipped, every bump dropped the
 * database and synced again. Every row here is reconstructible from the server (see `Entities.kt`),
 * so that was safe, and it saved writing migrations. It was not free: the drop took every
 * downloaded body with it, every list was paged again from the top, and to the person updating the
 * app it looked like their mail reloading from nothing — on every release that touched the schema.
 *
 * So from 11 each bump comes with a migration, and the destructive fallback is kept only for the
 * versions before it, which have no exported path forward worth writing, and for a downgrade, which
 * only a development build does. A bump without a migration now fails to open rather than quietly
 * wiping the cache; `DatabaseUpgradeTest` runs the real migration against the exported schema.
 *
 * Most bumps are columns, and Room writes those itself from the exported schemas: an
 * [AutoMigration] per version, a `@ColumnInfo(defaultValue)` on any column that is not null. A
 * column whose correct value is not its default, as 12's are, says so in its spec.
 *
 * Version 12 is the conversation's deleted messages — `ThreadEntity.binnedCount` and
 * `binnedReceivedAt` — and the reply headers the composer reads from the cache: the five
 * `EmailBodyEntity` columns from `hasReplyHeaders` to `references`. See [FromV11].
 *
 * Version 15 is the accounts' own colours (#132), `AccountEntity.color` and `darkColor`: null until
 * the next directory refresh writes them from the Session, and null is the colour the app drew
 * before, so the plain auto-migration is the whole of it.
 *
 * Version 16 is tasks (#130): the `task_lists` and `tasks` tables and the two task cursors on the
 * account, all empty until the first refresh, so the plain auto-migration is the whole of it.
 *
 * The exported schemas are checked in, and must be: they are what every auto-migration is written
 * from, so an entity and its exported description drifting apart would produce a migration to a
 * schema that was never true.
 */
@Database(
    entities =
        [
            AccountEntity::class,
            MailboxEntity::class,
            ThreadEntity::class,
            EmailEntity::class,
            EmailBodyEntity::class,
            AttachmentEntity::class,
            FeedEntryEntity::class,
            FeedCursorEntity::class,
            IdentityEntity::class,
            CalendarEntity::class,
            CalendarEventEntity::class,
            CalendarOccurrenceEntity::class,
            InboxTabEntity::class,
            UnifiedInboxEntity::class,
            TaskListEntity::class,
            TaskEntity::class,
            CollectionStateEntity::class,
        ],
    version = 30,
    exportSchema = true,
    autoMigrations =
        [
            AutoMigration(from = 11, to = 12, spec = PlMailDatabase.FromV11::class),
            AutoMigration(from = 12, to = 13),
            AutoMigration(from = 13, to = 14, spec = PlMailDatabase.FromV13::class),
            AutoMigration(from = 14, to = 15),
            AutoMigration(from = 15, to = 16),
            // Tasks remember how they repeat, for the editor (#130).
            AutoMigration(from = 16, to = 17),
            // Pins (#105): a flag on emails and conversations.
            AutoMigration(from = 17, to = 18),
            // List view (#106): the account's answer, and a row's email.
            AutoMigration(from = 18, to = 19),
            // Calendar and task cursors for accounts without mail (#158).
            AutoMigration(from = 19, to = 20),
            // Sending addresses: which may be removed, and whom they copy (#119).
            AutoMigration(from = 20, to = 21),
            // And whether that Bcc is the account's (#931).
            AutoMigration(from = 21, to = 22),
            // Labels listed under their account (#108).
            AutoMigration(from = 22, to = 23),
            // Lists join their rows by (account, conversation) and (account, email).
            AutoMigration(from = 23, to = 24),
            // Gmail reactions (#237): four columns, and the lists paged again.
            AutoMigration(from = 24, to = 25, spec = PlMailDatabase.FromV24::class),
            // Conversations holding a draft (#248), and the lists paged again.
            AutoMigration(from = 25, to = 26, spec = PlMailDatabase.FromV25::class),
            // Lists left stale by the clearings above, paged again (#236).
            AutoMigration(from = 26, to = 27, spec = PlMailDatabase.FromV26::class),
            // Shared mailboxes and what one may do in them (#193).
            AutoMigration(from = 27, to = 28),
            // An address's default Reply-To (#264), and who has a conversation (#255).
            AutoMigration(from = 28, to = 29, spec = PlMailDatabase.FromV28::class),
            // Rows of the merged label list, and labels listed apart (#293).
            AutoMigration(from = 29, to = 30),
        ],
)
abstract class PlMailDatabase : RoomDatabase() {

    abstract fun accounts(): AccountDao

    abstract fun mailboxes(): MailboxDao

    abstract fun threads(): ThreadDao

    abstract fun emails(): EmailDao

    abstract fun feed(): FeedDao

    abstract fun identities(): IdentityDao

    abstract fun calendars(): CalendarDao

    abstract fun calendarEvents(): CalendarEventDao

    abstract fun inboxTabs(): InboxTabDao

    abstract fun unifiedInboxes(): UnifiedInboxDao

    abstract fun tasks(): TaskDao

    abstract fun collectionStates(): CollectionStateDao

    companion object {
        const val NAME = "plmail.db"

        fun create(context: Context): PlMailDatabase =
            Room.databaseBuilder(context, PlMailDatabase::class.java, NAME)
                // The versions from before migrations were written, and a
                // downgrade. Safe because nothing here is irreplaceable -- the
                // credential lives behind the Keystore and the rest re-syncs --
                // but no longer the answer to every bump: see the class.
                .fallbackToDestructiveMigrationFrom(dropAllTables = true, *BEFORE_MIGRATIONS)
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                .build()

        /** Every version before the first one migrated from. */
        private val BEFORE_MIGRATIONS = (1..10).toList().toIntArray()
    }

    /**
     * From v0.4.1's schema: seven new columns, and the cursors cleared.
     *
     * The columns arrive at their defaults, and two of those are wrong for rows already here: a
     * conversation's deleted messages are counted as none, so it counts them outside Trash until
     * something rewrites it. Clearing every account's sync cursors makes the next sync page the
     * lists again, which rewrites every conversation on them with the counts the page brings — what
     * the drop used to do, without throwing away the bodies already downloaded.
     */
    class FromV11 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE accounts SET emailState = NULL, threadState = NULL")
        }
    }

    /**
     * From v0.4.4's schema: the sender pictures (#118), and the cursors cleared.
     *
     * The two columns arrive null, which reads as "initials" — right for a server without pictures
     * and wrong for one with them, until something rewrites each row. Clearing the cursors makes
     * the next sync page the lists again, as [FromV11] does, so the pictures appear on the mail
     * already here rather than only on what arrives next.
     */
    class FromV13 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE accounts SET emailState = NULL, threadState = NULL")
        }
    }

    /**
     * Gmail reactions (#237). The new columns arrive empty, which reads as "no reactions, none to
     * send" — so a reaction already on the phone would stay a message of its own with an emoji for
     * a body, and the chips it belongs under would never show. Clearing the cursors pages the lists
     * again, as [FromV13] does for pictures, and writes every row with what the server says now.
     */
    class FromV24 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE accounts SET emailState = NULL, threadState = NULL")
        }
    }

    /**
     * From schema version 25: `threads.hasDraft` (#248).
     *
     * The column arrives false on every row, which is wrong for a conversation that already holds a
     * draft, and nothing would correct it until that conversation next changed. Clearing the
     * cursors pages the lists again, as [FromV24] does, and every row is written with its drafts.
     */
    class FromV25 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE accounts SET emailState = NULL, threadState = NULL")
        }
    }

    /**
     * From schema version 26: every list is paged again (#236).
     *
     * The clearings above reached only the list opened first after the update. The others — Sent
     * and Spam, usually — took the cursor that list brought for their own and kept their old rows,
     * so a list is now paged again when it has no cursor of its own, and this takes them all.
     */
    class FromV26 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("DELETE FROM feed_cursors")
        }
    }

    /**
     * From schema version 28: whom a conversation is given to (#255), and its newest sender, answer
     * and files (#257). They arrive empty on every row, so the lists are paged again.
     */
    class FromV28 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("DELETE FROM feed_cursors")
        }
    }
}
