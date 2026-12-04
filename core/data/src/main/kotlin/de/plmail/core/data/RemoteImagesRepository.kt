package de.plmail.core.data

import de.plmail.core.datastore.RemoteImagePrefs
import de.plmail.core.datastore.RemoteImagesStore
import de.plmail.jmap.methods.TrustedImageSender
import de.plmail.jmap.methods.TrustedImageSenderGet
import de.plmail.jmap.methods.TrustedImageSenderSet
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** Whether a sender's images load without asking, and why (#57). */
enum class ImageTrust {
    /** Ask, per message: no list on the server, or the sender is not on it. */
    ASK,

    /** The sender is on the user's list, and can be taken off it. */
    TRUSTED,

    /** The user loads every message's images, a switch only the web has. */
    ALWAYS,
}

/** The list as last read, for the reader (#57): whether there is one, and a sender's answer. */
class ImageChoices(val isAvailable: Boolean, private val answer: (String?) -> ImageTrust) {
    fun trustFor(sender: String?): ImageTrust = answer(sender)
}

/** [prefs]'s answer for [sender]. */
internal fun RemoteImagePrefs.trustFor(sender: String?): ImageTrust =
    when {
        !isAvailable -> ImageTrust.ASK
        alwaysShow -> ImageTrust.ALWAYS
        sender != null &&
            trusted.any { (kind, address) ->
                TrustedImageSender(address = address, kind = kind).trusts(sender)
            } -> ImageTrust.TRUSTED
        else -> ImageTrust.ASK
    }

/**
 * The web's "Always show images from this sender", on the phone (#57): one list, the server's, so a
 * sender trusted in the browser loads here and the other way round (pl_mail#934).
 *
 * Read on [refresh] and after every change, and kept in [RemoteImagesStore] for offline. A server
 * without the extension has no list, and there is no list of the phone's own either: two lists
 * would disagree about whose images load, and nobody could tell which one applied.
 */
@Singleton
class RemoteImagesRepository
@Inject
constructor(private val clients: AccountClients, private val store: RemoteImagesStore) {

    suspend fun current(): ImageChoices {
        val prefs = store.current()
        return ImageChoices(prefs.isAvailable) { prefs.trustFor(it) }
    }

    /** Failures keep what was read last, which is right for a phone that is offline. */
    suspend fun refresh() {
        try {
            val client = clients.current() ?: return
            val session = client.session()

            if (!session.hasTrustedImageSenders) {
                store.clear()
                return
            }

            val request = RequestBuilder(using = Capability.USING_REMOTE_IMAGES)
            val get = request.add(TrustedImageSenderGet())

            store.setServer(session.alwaysShowImages, client.send(request).result(get).pairs())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            // See the docblock.
        }
    }

    /** "Always show pictures from" [sender]. */
    suspend fun trust(sender: String) = write(TrustedImageSenderSet(trust = listOf(sender)))

    /** "Stop showing pictures from" [sender]: its domain's entry and matching patterns go too. */
    suspend fun distrust(sender: String) = write(TrustedImageSenderSet(distrust = listOf(sender)))

    private suspend fun write(set: TrustedImageSenderSet) {
        val client = clients.current() ?: error("There is no connection to this server.")
        val request = RequestBuilder(using = Capability.USING_REMOTE_IMAGES)
        val written = request.add(set)
        val read = request.add(TrustedImageSenderGet())
        val results = client.send(request)

        store.setServer(client.session().alwaysShowImages, results.result(read).pairs())
        results.result(written).notCreated.values.firstOrNull()?.let {
            error(it.description.orEmpty())
        }
    }

    private fun de.plmail.jmap.methods.TrustedImageSenderGetResult.pairs() = list.map {
        it.kind to it.address
    }
}
