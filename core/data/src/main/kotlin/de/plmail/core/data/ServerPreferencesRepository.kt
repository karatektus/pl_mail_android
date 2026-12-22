package de.plmail.core.data

import de.plmail.core.datastore.ServerPreferences
import de.plmail.core.datastore.ServerPreferencesStore
import de.plmail.jmap.methods.PreferencesGet
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * The settings the web and the phone share and the app acts on: the undo send time (#251) and which
 * reply comes first (#242). Read whenever the app comes to the front, like the other server-held
 * settings, and after one is changed here.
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
                )
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // See the docblock.
        }
    }
}
