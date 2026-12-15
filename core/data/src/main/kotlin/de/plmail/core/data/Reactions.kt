package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.jmap.methods.EmailGet
import de.plmail.jmap.methods.EmailReact
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.JmapError
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

/**
 * Sending a Gmail reaction (#237, pl_mail#1151).
 *
 * The server does everything that matters: it builds the reaction, sends it to everybody on the
 * message, stores it, and refuses what Gmail would not draw. The app only asks, and then reads the
 * message's chips again in the same request, so the user's own one appears without waiting for a
 * sync.
 */
class Reactions
@Inject
constructor(
    private val database: PlMailDatabase,
    private val clients: AccountClients,
) {

    /**
     * Reacts to the email stored as [emailUid] with [emoji].
     *
     * A refusal carries the server's error type, and its sentence where it sent one.
     */
    suspend fun react(emailUid: String, emoji: String): ReactOutcome {
        val email = database.emails().byUid(emailUid) ?: return ReactOutcome.Failed
        val account = database.accounts().byUid(email.accountKey) ?: return ReactOutcome.Failed
        val client = clients.forAccount(email.accountKey) ?: return ReactOutcome.Failed
        val accountId = AccountId(account.accountId)
        val id = EmailId(email.emailId)

        return try {
            val request = RequestBuilder(using = Capability.USING_REACTIONS)
            val sent = request.add(EmailReact(accountId, id, emoji))
            // After the send, in the same request: calls run in order, and
            // the server stores the reaction before it answers.
            val reread =
                request.add(
                    EmailGet(
                        accountId = accountId,
                        ids = listOf(id),
                        properties = listOf("id", "reactions", "canReact"),
                    )
                )
            val results = client.send(request)

            results.result(sent)
            results.resultOrNull(reread)?.list?.firstOrNull()?.let { fresh ->
                database
                    .emails()
                    .setReactions(
                        emailUid,
                        fresh.reactions.takeIf { it.isNotEmpty() }?.let(ReactionChips::encode),
                        fresh.canReact,
                    )
            }

            ReactOutcome.Sent
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failed: JmapError.MethodFailed) {
            ReactOutcome.Refused(failed.type, failed.description)
        } catch (_: Throwable) {
            ReactOutcome.Failed
        }
    }
}

/** How a reaction went (#237). */
sealed interface ReactOutcome {
    data object Sent : ReactOutcome

    /**
     * The server said no: [type] is the JMAP error (`invalidArguments` for anything that is not one
     * emoji, `forbidden` for a refusal), [description] its sentence where it sent one.
     */
    data class Refused(val type: String, val description: String?) : ReactOutcome {
        /** Not one emoji: the one refusal a person can cause, from the "More" field. */
        val isNotAnEmoji: Boolean
            get() = "invalidArguments" == type
    }

    /** It never got an answer: no connection, or the message is gone from the phone. */
    data object Failed : ReactOutcome
}
