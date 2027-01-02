package de.plmail.core.data

import de.plmail.core.datastore.EncryptionRules
import de.plmail.core.datastore.ServerListLook
import de.plmail.core.datastore.ServerPreferences
import de.plmail.core.datastore.ServerPreferencesStore
import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.methods.JmapMessageList
import de.plmail.jmap.methods.PreferencesGet
import de.plmail.jmap.methods.PreferencesSet
import de.plmail.jmap.methods.UserSettingsGet
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * The settings the web and the phone share and the app acts on: the undo send time (#251), which
 * reply comes first (#242), those the list, the reader and the drawer follow (#257), and how mail
 * built here is encrypted and signed (#274). Read whenever the app comes to the front, like the
 * other server-held settings, and after one is changed here.
 */
@Singleton
class ServerPreferencesRepository
@Inject
constructor(private val clients: AccountClients, private val store: ServerPreferencesStore) {

    val prefs: Flow<ServerPreferences> = store.prefs

    suspend fun current(): ServerPreferences = prefs.first()

    /** Failures keep what was read last, which is right for a phone that is offline. */
    suspend fun refresh() {
        try {
            val client = clients.current() ?: return

            if (!client.session().hasPreferences) {
                store.set(ServerPreferences())
                return
            }

            val request = RequestBuilder(using = Capability.USING_PREFERENCES)
            val get = request.add(PreferencesGet())
            val read = client.send(request).result(get).list.firstOrNull() ?: return

            store.set(
                ServerPreferences(
                        undoSendSeconds = read.undoSendSeconds,
                        replyAllByDefault = read.replyAllByDefault == true,
                        newestFirst = read.newestFirst,
                        markReadAfter = read.markReadAfter,
                        forwardQuoteFolded = read.forwardQuoteFolded != false,
                        list = read.messageList.toLook(),
                        searchSort = read.searchSort,
                        startMailbox = read.startMailbox,
                        encryption =
                            EncryptionRules(
                                protectSubject = read.protectSubject != false,
                                attachPublicKey = read.attachPublicKey == true,
                                signPlainMail = read.signPlainMail == true,
                                blockPartialEncryption = read.blockPartialEncryption == true,
                            ),
                    )
                    .with(described(client))
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // See the docblock.
        }
    }

    /**
     * Where the app opens (#282, pl_mail#1403), as [StartPlace] writes it. Kept here at once so the
     * next start opens there; false when the server did not take it, and then nothing changed.
     */
    suspend fun setStartMailbox(value: String): Boolean {
        val client = clients.current() ?: return false

        if (!client.session().hasPreferences) return false

        val request = RequestBuilder(using = Capability.USING_PREFERENCES)
        val set = request.add(PreferencesSet(mapOf("startMailbox" to JsonPrimitive(value))))

        if (client.send(request).result(set).notUpdated.isNotEmpty()) return false

        store.set(current().copy(startMailbox = value))

        return true
    }

    /**
     * The settings only `UserSettings/get` has, by id; empty before v0.6.0. A failure is not caught
     * here, so it leaves everything as it was read last rather than putting these back to nothing.
     */
    private suspend fun described(client: JmapClient): Map<String, JsonElement> {
        if (client.session().userSettings == null) return emptyMap()

        val request = RequestBuilder(using = Capability.USING_USER_SETTINGS)
        val get = request.add(UserSettingsGet(ids = DESCRIBED))

        return client.send(request).result(get).list.associate { it.id to it.value }
    }
}

/** A server setting's id for a folder behind "More" starts with this. */
private const val MORE = "sidebarMore."

private val FOLDERS =
    listOf("unread", "starred", "sent", "drafts", "snoozed", "archive", "spam", "trash")

/** What [ServerPreferencesRepository] reads from the described settings. */
internal val DESCRIBED = listOf("autoAdvance", "clock") + FOLDERS.map { MORE + it }

/** These preferences with the [described] settings in them; one that is missing changes nothing. */
internal fun ServerPreferences.with(described: Map<String, JsonElement>): ServerPreferences =
    copy(
        autoAdvance = described["autoAdvance"].text(),
        clock = described["clock"].text(),
        foldersBehindMore =
            FOLDERS.filterTo(LinkedHashSet()) {
                (described[MORE + it] as? JsonPrimitive)?.booleanOrNull == true
            },
    )

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull

private fun JmapMessageList?.toLook(): ServerListLook =
    if (this == null) ServerListLook()
    else
        ServerListLook(
            tabUnreadCount = tabUnreadCount,
            attachments = attachments,
            labels = labels,
            sender = sender,
            date = date,
            messageCount = messageCount,
            replied = replied,
            star = star,
        )
