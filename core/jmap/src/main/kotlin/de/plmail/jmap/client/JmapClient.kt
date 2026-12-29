package de.plmail.jmap.client

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.JmapError
import de.plmail.jmap.protocol.MethodResults
import de.plmail.jmap.protocol.ProblemDocument
import de.plmail.jmap.protocol.RequestBuilder
import de.plmail.jmap.protocol.Session
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Talks to one plMail server.
 *
 * Everything above this works in terms of typed methods and results; everything below is
 * [JmapTransport]. The client owns exactly three concerns that do not belong on either side:
 * discovering the session, keeping to the server's concurrency limit, and turning HTTP-shaped
 * failures into [JmapError].
 */
class JmapClient(
    private val discoveryUrl: String,
    private val credential: Credential,
    private val transport: JmapTransport,
) {
    /** Internal so a test can hold it, the one way to make the #283 race happen on demand. */
    internal val sessionLock = Mutex()
    private var cachedSession: Session? = null
    private var inFlight: CompletableDeferred<Session>? = null
    private var gate: RequestGate? = null

    /**
     * The Session, fetched once and shared.
     *
     * Single-flighted: at launch the sidebar, the feed and every account's syncer all want it at
     * the same moment, and ten callers must cause one request rather than ten. They share the
     * in-flight result, so a failure reaches all of them and the *next* caller retries rather than
     * inheriting a cached error.
     *
     * **The fetcher being cancelled is not a failure (#283).** Whichever caller fetches does so in
     * its own coroutine, and that coroutine may be a screen or a worker that goes away mid-request.
     * The other callers did not go away: they ask again rather than receive somebody else's
     * cancellation, which would silently end a coroutine that was never cancelled.
     */
    suspend fun session(): Session {
        while (true) {
            cachedSession?.let {
                return it
            }

            // Ownership is decided inside the lock and never re-derived from
            // shared state afterwards. Comparing against `inFlight` later looks
            // equivalent and is not: another caller can clear it between the
            // release and the check, and the fetcher then awaits a deferred only it
            // will ever complete — a deadlock that needs a race to reproduce.
            var isOwner = false

            val waitOn = sessionLock.withLock {
                cachedSession?.let {
                    return it
                }

                inFlight
                    ?: CompletableDeferred<Session>().also {
                        inFlight = it
                        isOwner = true
                    }
            }

            if (!isOwner) {
                try {
                    return waitOn.await()
                } catch (_: FetcherCancelled) {
                    continue
                }
            }

            return fetchAsOwner(waitOn)
        }
    }

    /**
     * Fetches the session for every caller waiting on [waitOn], and settles it whatever happens.
     *
     * Settling runs under [NonCancellable] because it is the one thing that must not be skipped. A
     * cancelled coroutine that finds [sessionLock] taken is thrown out of `withLock` before it gets
     * the lock (#283); here that left `inFlight` set and [waitOn] never completed, so every later
     * caller waited on it forever. The waiters inside `BodyDownloads` held the account's lock while
     * they did, and no conversation downloaded again until the process was killed.
     *
     * `inFlight` is cleared only while it is still [waitOn]: [invalidateSession] may have cleared
     * it meanwhile and a newer fetch taken its place, which is not this fetch's to end.
     */
    private suspend fun fetchAsOwner(waitOn: CompletableDeferred<Session>): Session {
        val fetched =
            try {
                fetchSession()
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    sessionLock.withLock { if (inFlight === waitOn) inFlight = null }

                    waitOn.completeExceptionally(
                        if (error is CancellationException) FetcherCancelled() else error
                    )
                }

                throw error
            }

        withContext(NonCancellable) {
            sessionLock.withLock {
                cachedSession = fetched
                gate = RequestGate(fetched.core.maxConcurrentRequests)
                if (inFlight === waitOn) inFlight = null
            }

            waitOn.complete(fetched)
        }

        return fetched
    }

    /**
     * What the callers waiting on a session fetch receive when the coroutine fetching it was
     * cancelled: a reason to ask again, never thrown out of [session].
     */
    private class FetcherCancelled : Exception() {
        override fun fillInStackTrace(): Throwable = this
    }

    /**
     * Forgets the cached session.
     *
     * Call on foreground and after recovering from a 401. The URLs in it are the server's to
     * change, and a client that caches them across a reverse proxy reconfiguration silently keeps
     * talking to the old place.
     */
    suspend fun invalidateSession() {
        sessionLock.withLock {
            cachedSession = null
            inFlight = null
        }
    }

    /** Confirms an address and credential actually work, and reports what the server says it is. */
    suspend fun verify(): Session {
        invalidateSession()
        return session()
    }

    /**
     * GETs a path on this server — a sender picture's — with the credential every JMAP request
     * carries, and hands back the answer whatever its status.
     *
     * Resolved against the session's `apiUrl`, so the request goes to the origin the API is served
     * from: the same host, port and reverse proxy, through the same pinned transport. Buffered,
     * because what is fetched this way is a picture a few kilobytes long.
     */
    suspend fun fetchPath(path: String): HttpResponse {
        val url = java.net.URI(session().apiUrl).resolve(path).toString()

        return withPermit {
            transport.send(
                HttpRequest(
                    url = url,
                    method = "GET",
                    headers = mapOf("Authorization" to credential.authorizationHeader),
                )
            )
        }
    }

    /** Sends one batch of method calls. */
    suspend fun send(builder: RequestBuilder): MethodResults {
        require(!builder.isEmpty) { "Refusing to send a request with no method calls." }

        val session = session()
        val body =
            Json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), builder.build())
        val encoded = body.encodeToByteArray()

        if (encoded.size > session.core.maxSizeRequestObject) {
            throw JmapError.RequestRejected(
                type = "requestTooLarge",
                status = 0,
                detail =
                    "This request is ${encoded.size} bytes; the server accepts " +
                        "${session.core.maxSizeRequestObject}. Split the batch.",
            )
        }

        val response = withPermit {
            transport.send(
                HttpRequest(
                    url = session.apiUrl,
                    method = "POST",
                    headers =
                        mapOf(
                            "Content-Type" to "application/json",
                            "Accept" to "application/json",
                            "Authorization" to credential.authorizationHeader,
                        ),
                    body = encoded,
                )
            )
        }

        return MethodResults.decode(response.body, response.status)
    }

    /**
     * Uploads bytes and gets back a blob id (RFC 8620 §6.1).
     *
     * Not a method call — a plain POST of raw bytes with the media type in `Content-Type`. The
     * ceiling comes from the live session rather than a constant, so an instance configured for
     * larger uploads is not second-guessed by its own client.
     *
     * Uploaded blobs are **scratch space** that the server sweeps on a timer, which is why compose
     * uploads at send time rather than when a file is picked: a draft left open overnight would
     * otherwise be sent with its attachments already collected.
     */
    suspend fun upload(data: ByteArray, contentType: String, accountId: AccountId): UploadedBlob {
        require(data.isNotEmpty()) { "Refusing to upload an empty file." }

        val session = session()

        if (data.size > session.core.maxSizeUpload) {
            throw JmapError.RequestRejected(
                type = "tooLarge",
                status = 413,
                detail =
                    "This file is ${data.size} bytes; the server accepts at most " +
                        "${session.core.maxSizeUpload}.",
            )
        }

        val url = session.uploadUrl.expandTemplate(mapOf("accountId" to accountId.value))

        val response = withPermit {
            transport.send(
                HttpRequest(
                    url = url,
                    method = "POST",
                    headers =
                        mapOf(
                            "Content-Type" to contentType,
                            "Accept" to "application/json",
                            "Authorization" to credential.authorizationHeader,
                        ),
                    body = data,
                )
            )
        }

        if (!response.isSuccess) {
            throw MethodResults.problemFrom(response.bodyAsText(), response.status)
        }

        return runCatching {
            MethodResults.JMAP_JSON.decodeFromString<UploadedBlob>(response.bodyAsText())
        }
            .getOrElse {
                throw JmapError.MalformedResponse("The upload response was not an upload object.")
            }
    }

    /**
     * Downloads one blob into [sink] and returns how many bytes arrived.
     *
     * The URL is built from the session's own `downloadUrl` template, never assembled here: the
     * blob endpoint sits behind whatever reverse proxy the user has put in front of their server,
     * and that is theirs to reconfigure. [name] and [type] are template variables rather than
     * decoration — the server uses them for the `Content-Disposition` filename and the
     * `Content-Type` it answers with, so a download asked for with the wrong type comes back
     * labelled wrongly and opens in the wrong app.
     *
     * Streamed rather than buffered. A message may carry fifty megabytes by this server's own
     * advertised limit, and `send` would put all of it on the heap of a phone that is also holding
     * a WebView.
     *
     * Throws [JmapError.RequestRejected] on a non-2xx, because a blob that is gone — swept upload,
     * message deleted on another device — is a normal outcome the caller has to be able to name.
     */
    suspend fun download(
        accountId: AccountId,
        blobId: String,
        name: String,
        type: String,
        sink: java.io.OutputStream,
    ): Long {
        val transport =
            transport as? DownloadingTransport
                ?: throw IllegalStateException(
                    "This transport cannot stream a download; blobs must not be buffered."
                )

        val session = session()

        val url =
            session.downloadUrl.expandTemplate(
                mapOf(
                    "accountId" to accountId.value,
                    "blobId" to blobId,
                    "name" to name,
                    "type" to type,
                )
            )

        return withPermit {
            transport.download(
                HttpRequest(
                    url = url,
                    method = "GET",
                    headers = mapOf("Authorization" to credential.authorizationHeader),
                )
            ) { body ->
                if (!body.isSuccess) {
                    throw JmapError.RequestRejected(
                        type = "blobNotFound",
                        status = body.status,
                        detail = "The server would not hand over blob $blobId.",
                    )
                }

                body.bytes.copyTo(sink)
            }
        }
    }

    /**
     * A connection file's preview (#182, pl_mail#943), or null when it has none or the server has
     * no previews at all. Read whole: a preview is a few dozen kilobytes, and it goes straight to
     * an image decoder.
     */
    suspend fun integrationThumbnail(integrationId: String, fileId: String): Thumbnail? {
        val transport = transport as? DownloadingTransport ?: return null
        val template = session().integrationThumbnailUrl ?: return null
        val url =
            template.expandTemplate(mapOf("integrationId" to integrationId, "fileId" to fileId))

        return withPermit {
            transport.download(
                HttpRequest(
                    url = url,
                    method = "GET",
                    headers = mapOf("Authorization" to credential.authorizationHeader),
                )
            ) { body ->
                if (!body.isSuccess) null
                else
                    Thumbnail(
                        bytes = body.bytes.readBytes(),
                        type = body.contentType?.substringBefore(';')?.trim() ?: "image/jpeg",
                    )
            }
        }
    }

    /** A preview's bytes and the image type the server gave them. */
    class Thumbnail(val bytes: ByteArray, val type: String)

    /**
     * Runs [body] holding one concurrency permit.
     *
     * Before the first session arrives there is no advertised limit to respect, and the only
     * request in flight is the discovery one — so the permit is skipped rather than guessed at.
     */
    suspend fun <T> withPermit(body: suspend () -> T): T = gate?.withPermit(body) ?: body()

    /** Holds a permit for as long as a long-lived connection is open. */
    suspend fun reservePermit(): RequestGate.Reservation? = gate?.reserve()

    private suspend fun fetchSession(): Session {
        val response =
            transport.send(
                HttpRequest(
                    url = discoveryUrl,
                    method = "GET",
                    headers =
                        mapOf(
                            "Accept" to "application/json",
                            "Authorization" to credential.authorizationHeader,
                        ),
                )
            )

        // An SSO gateway in front of the host (#94) shows up as one of two things here: a redirect
        // to its sign-in page, followed to a 200 or whatever that page answers, or a 401 of its
        // own. Both are told apart only after the answer failed to be a session, so nothing a
        // working server does can be mistaken for them.
        val gateway = response.gatewayHost(discoveryUrl)

        when {
            response.status == 401 -> {
                val problem = runCatching {
                    MethodResults.JMAP_JSON.decodeFromString<ProblemDocument>(response.bodyAsText())
                }
                    .getOrNull()

                if (gateway != null) throw JmapError.BehindGateway(gateway)
                if (response.isForeignChallenge(problemParsed = problem != null)) {
                    throw JmapError.BehindGateway(hostIn(discoveryUrl))
                }

                throw JmapError.NotAuthenticated(problem?.detail)
            }
            !response.isSuccess ->
                throw gateway?.let(JmapError::BehindGateway)
                    ?: JmapError.UnexpectedStatus(response.status)
        }

        return runCatching {
            MethodResults.JMAP_JSON.decodeFromString<Session>(response.bodyAsText())
        }
            .getOrElse {
                throw gateway?.let(JmapError::BehindGateway)
                    ?: JmapError.MalformedResponse(
                        "$discoveryUrl did not return a JMAP session. Is that the right address?"
                    )
            }
    }
}

/** What `POST {uploadUrl}` answers with. */
@kotlinx.serialization.Serializable
data class UploadedBlob(
    val accountId: String = "",
    val blobId: String,
    val type: String = "application/octet-stream",
    val size: Long = 0,
)

/**
 * Fills in an RFC 6570 template of the simple `{name}` variety, which is all the session's URLs
 * use.
 *
 * Values are percent-encoded, because a blob's filename segment reaches this straight from a
 * message's headers and can contain anything at all.
 */
internal fun String.expandTemplate(values: Map<String, String>): String =
    values.entries.fold(this) { url, (key, value) ->
        url.replace("{$key}", java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20"))
    }
