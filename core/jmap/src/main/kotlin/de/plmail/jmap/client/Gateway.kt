package de.plmail.jmap.client

import java.net.URI

/**
 * Where an SSO gateway's sign-in page came from, if this response is one; null when it is not
 * (#94).
 *
 * A gateway guarding the whole host redirects a request without its cookie to a sign-in page —
 * Pangolin to its dashboard, Authentik through its outpost to its own host — and OkHttp follows, so
 * the evidence is that the answer came from somewhere other than where the request went.
 *
 * Another path or another host, not merely another address: `http://` redirected to `https://` on
 * the same path is the server's own redirect and is followed by the real answer, so it must not
 * count. Only called once the answer has already failed to be what was asked for, so a server that
 * legitimately redirects and then answers properly never reaches here.
 */
internal fun HttpResponse.gatewayHost(requested: String): String? {
    val answered = url?.let { runCatching { URI(it) }.getOrNull() } ?: return null
    val asked = runCatching { URI(requested) }.getOrNull() ?: return null

    val samePlace =
        answered.host.equals(asked.host, ignoreCase = true) &&
            answered.path.orEmpty().trimEnd('/') == asked.path.orEmpty().trimEnd('/')

    return if (samePlace) null else answered.host ?: asked.host
}

/**
 * Whether a 401 came from something other than plMail.
 *
 * plMail's carries an `application/problem+json` body and a `WWW-Authenticate` realm naming it.
 * Authentik with header interception on answers an app password it cannot use with a 401 of its own
 * and no redirect, which read as plMail's would tell the person their app password is wrong when it
 * is fine. [problemParsed] is whether the body decoded as a problem document; both signs have to be
 * missing, so a plMail that drops one of them still reads as plMail.
 */
internal fun HttpResponse.isForeignChallenge(problemParsed: Boolean): Boolean =
    status == 401 &&
        !problemParsed &&
        header("WWW-Authenticate")?.contains("plMail", ignoreCase = true) != true

/** The host of [url], for naming it in an error; the URL itself when it has none. */
internal fun hostIn(url: String): String = runCatching { URI(url).host }.getOrNull() ?: url
