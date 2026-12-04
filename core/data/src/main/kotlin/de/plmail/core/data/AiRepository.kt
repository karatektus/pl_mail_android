package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.jmap.methods.AiJob
import de.plmail.jmap.methods.AiJobCreate
import de.plmail.jmap.methods.AiJobGet
import de.plmail.jmap.methods.AiJobStop
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.AiCapability
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jsoup.Jsoup

/** Why the server would not start an AI job: a SetError's type and plMail's reason. */
class AiRefused(val type: String, val reason: String?, message: String?) :
    Exception(message ?: reason ?: type)

/**
 * What the screens ask of the server's AI (#184), as an interface so a screen's logic can be tested
 * against a fake that answers without a server. [AiRepository] is the real one.
 */
interface AiService {
    suspend fun capability(): AiCapability?

    fun translate(accountKey: String, emailId: String, language: String): Flow<AiJob>

    fun summarise(
        accountKey: String,
        threadId: String,
        full: Boolean = false,
        onlyStored: Boolean = false,
    ): Flow<AiJob>

    fun write(
        accountKey: String,
        task: String,
        draftHtml: String,
        subject: String,
        inReplyToEmailId: String?,
        note: String?,
    ): Flow<AiJob>

    suspend fun stop(accountKey: String, jobId: String)
}

/**
 * The web's AI features on the phone (#184, pl_mail#946): writing help, summaries, translations.
 *
 * **The server asks the model, never the phone.** The app names a feature and what it is about — an
 * email, a conversation, the draft — and the server sends it to the model it was configured with,
 * under the switches the installation and the person set. No host, model or key reaches the phone.
 *
 * **One generic job, polled.** A model can be silent for half a minute while it loads, and a phone
 * holds a connection badly, so the server answers a start at once and the phone asks how far it has
 * got every [POLL_MILLIS]. [run] is that loop for any feature, including ones added after this was
 * written; the typed calls below are the three features the app draws.
 */
@Singleton
class AiRepository
@Inject
constructor(private val clients: AccountClients, private val database: PlMailDatabase) : AiService {

    /** What this person may ask for; null on a server without AI, or one that cannot be reached. */
    override suspend fun capability(): AiCapability? =
        try {
            clients.current()?.session()?.ai
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }

    /**
     * Starts [feature] with [input] in [accountKey] and follows it to the end: every state the
     * server reports, the last one finished. Throws [AiRefused] when the server will not start it.
     * Cancelling the collector stops following, not the job: the server finishes and keeps a
     * summary or translation for next time. [stop] is what drops it.
     */
    fun run(
        accountKey: String,
        feature: String,
        input: JsonObject,
        onlyStored: Boolean = false,
    ): Flow<AiJob> = flow {
        val client =
            clients.forAccount(accountKey) ?: error("There is no connection to this server.")
        val accountId = accountId(accountKey)

        val start = RequestBuilder(using = Capability.USING_AI)
        val create = start.add(AiJobCreate(accountId, feature, input, onlyStored))
        val started = client.send(start).result(create)

        val job =
            started.created?.get(AiJobCreate.CREATION_ID)
                ?: started.notCreated?.get(AiJobCreate.CREATION_ID).let { error ->
                    throw AiRefused(error?.type ?: "serverFail", error?.reason, error?.description)
                }

        emit(job)

        var current = job
        while (!current.isFinished) {
            delay(POLL_MILLIS)

            val poll = RequestBuilder(using = Capability.USING_AI)
            val get = poll.add(AiJobGet(accountId, listOf(current.id)))

            // Gone: stopped from elsewhere, or past the server's hour.
            current =
                client.send(poll).result(get).list.firstOrNull()
                    ?: current.copy(status = AiJob.FAILED, error = "notFound")
            emit(current)
        }
    }

    /** Drops [jobId]'s model call; nothing it was writing is kept. */
    override suspend fun stop(accountKey: String, jobId: String) {
        val client = clients.forAccount(accountKey) ?: return
        val request = RequestBuilder(using = Capability.USING_AI)
        request.add(AiJobStop(accountId(accountKey), listOf(jobId)))
        runCatching { client.send(request) }
    }

    /**
     * A message translated into the reader's language, [language] being the app's. Answered at once
     * when the web or another phone translated it already.
     */
    override fun translate(accountKey: String, emailId: String, language: String): Flow<AiJob> =
        run(
            accountKey,
            AiCapability.TRANSLATION,
            buildJsonObject {
                put("emailId", emailId)
                put("language", language)
            },
        )

    /**
     * A summary of [threadId]. [full] reads all of a long conversation, which can take minutes;
     * [onlyStored] shows what is stored and never asks the model.
     */
    override fun summarise(
        accountKey: String,
        threadId: String,
        full: Boolean,
        onlyStored: Boolean,
    ): Flow<AiJob> =
        run(
            accountKey,
            AiCapability.SUMMARY,
            buildJsonObject {
                put("threadId", threadId)
                put("full", full)
            },
            onlyStored,
        )

    /**
     * Writing help: [task] over [draftHtml], replying to [inReplyToEmailId] when there is one.
     * [note] is this attempt's instruction; null keeps the person's saved one.
     */
    override fun write(
        accountKey: String,
        task: String,
        draftHtml: String,
        subject: String,
        inReplyToEmailId: String?,
        note: String?,
    ): Flow<AiJob> =
        run(
            accountKey,
            AiCapability.WRITING,
            buildJsonObject {
                put("task", task)
                put("draft", plainText(draftHtml))
                put("subject", subject)
                inReplyToEmailId?.let { put("inReplyToEmailId", it) }
                note?.let { put("systemPrompt", it) }
            },
        )

    private suspend fun accountId(accountKey: String): AccountId =
        AccountId(
            database.accounts().byUid(accountKey)?.accountId ?: error("This account is not known.")
        )

    companion object {
        const val POLL_MILLIS = 1_000L

        /**
         * The draft as the model reads it: text with its paragraphs, the way the web sends the
         * composer's. Line breaks are kept, because a model rewriting a mail keeps its shape only
         * when it is shown one.
         */
        fun plainText(html: String): String {
            if (html.isBlank()) return ""

            val marked =
                html
                    .replace(Regex("(?i)<br\\s*/?>"), "\n")
                    .replace(Regex("(?i)</(p|div|li|h[1-6])>"), "\n\n")

            return Jsoup.parse(marked).wholeText().replace(Regex("\n{3,}"), "\n\n").trim()
        }

        /**
         * The model's plain text as HTML for the editor: paragraphs, line breaks, nothing else. The
         * editor draws a `<p>` without a gap, so an empty one stands between paragraphs, as a blank
         * line typed there would.
         */
        fun html(text: String): String =
            text
                .trim()
                .split(Regex("\n{2,}"))
                .filter { it.isNotBlank() }
                .joinToString("<p><br></p>") { paragraph ->
                    "<p>" +
                        paragraph.lines().joinToString("<br>") { line ->
                            line.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                        } +
                        "</p>"
                }
    }
}
