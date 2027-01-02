package de.plmail.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The person's settings on the server that the app acts on, as last read. Kept so they hold
 * offline; none is the phone's own.
 *
 * [newestFirst] is null from a server that does not publish it. [undoSendSeconds] is null from a
 * server that has no such setting, and 0 where undo is Off.
 *
 * The defaults are what the app did before it read the setting, so an older server changes nothing.
 */
@Serializable
data class ServerPreferences(
    val undoSendSeconds: Int? = null,
    val replyAllByDefault: Boolean = false,
    val newestFirst: Boolean? = null,
    /** Seconds until an open message counts as read: 0 at once, null never. */
    val markReadAfter: Int? = 0,
    /** Whether a forward starts with the original folded away. */
    val forwardQuoteFolded: Boolean = true,
    /** What opens once the open conversation has gone: `list`, `next` or `previous`. */
    val autoAdvance: String? = null,
    /** `12` or `24`, or null for what the language does. */
    val clock: String? = null,
    /** The drawer's folders kept behind "More", by the server's name for each. */
    val foldersBehindMore: Set<String> = emptySet(),
    val list: ServerListLook = ServerListLook(),
    /** The search order: `relevance`, or anything else for newest first. */
    val searchSort: String? = null,
    /**
     * Where the app opens, in the server's words (`inbox`, `all`, `label:Work`); null is the Inbox.
     */
    val startMailbox: String? = null,
    val encryption: EncryptionRules = EncryptionRules(),
)

/**
 * How the person wants mail encrypted and signed (#274). The server applies these to mail it
 * builds; mail built on this phone has to follow them here. The defaults are the server's.
 */
@Serializable
data class EncryptionRules(
    val protectSubject: Boolean = true,
    val attachPublicKey: Boolean = false,
    val signPlainMail: Boolean = false,
    val blockPartialEncryption: Boolean = false,
)

/** `messageList` in the server's words; a null is a word it did not send. */
@Serializable
data class ServerListLook(
    val tabUnreadCount: Boolean = false,
    val attachments: String? = null,
    val labels: String? = null,
    val sender: String? = null,
    val date: String? = null,
    val messageCount: Boolean = true,
    val replied: Boolean = false,
    val star: String? = null,
)

@Singleton
class ServerPreferencesStore @Inject constructor(private val preferences: DataStore<Preferences>) {

    val prefs: Flow<ServerPreferences> =
        preferences.data
            // The text first: the file holds much else, and this is read again on every write to
            // it.
            .map { stored -> stored[ALL] to stored.earlier() }
            .distinctUntilChanged()
            .map { (all, earlier) -> all?.let(::decoded) ?: earlier }

    suspend fun set(prefs: ServerPreferences) {
        preferences.edit { store ->
            store[ALL] = JSON.encodeToString(ServerPreferences.serializer(), prefs)
            store.remove(UNDO_SEND)
            store.remove(REPLY_ALL)
            store.remove(NEWEST_FIRST)
        }
    }

    private companion object {
        val ALL = stringPreferencesKey("server_prefs")

        // Where up to 0.5 kept the three it knew; read until the first refresh.
        val UNDO_SEND = intPreferencesKey("server_prefs.undo_send_seconds")
        val NEWEST_FIRST = booleanPreferencesKey("server_prefs.newest_first")
        val REPLY_ALL = booleanPreferencesKey("server_prefs.reply_all_by_default")

        val JSON = Json {
            ignoreUnknownKeys = true
            // Without it a null that is not the default ("never") would be left out as one.
            encodeDefaults = true
        }

        fun Preferences.earlier() =
            ServerPreferences(
                undoSendSeconds = this[UNDO_SEND],
                replyAllByDefault = this[REPLY_ALL] == true,
                newestFirst = this[NEWEST_FIRST],
            )

        fun decoded(text: String): ServerPreferences? = runCatching {
            JSON.decodeFromString(ServerPreferences.serializer(), text)
        }
            .getOrNull()
    }
}
