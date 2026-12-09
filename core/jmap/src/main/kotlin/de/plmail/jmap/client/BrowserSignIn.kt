package de.plmail.jmap.client

import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Signing in through the browser (#187, server side pl_mail#950).
 *
 * The app opens [url] in a browser tab. The server's page there is behind its ordinary login, so
 * the person signs in however they do on the web — password, two-factor, single sign-on — and
 * confirms this device. The page then opens the same `plmail://pair?host=…&code=…` link a pairing
 * QR code carries, and the app redeems it as it would a scanned one.
 *
 * The one difference is [verifier]. Any app can register the `plmail` scheme, so a code handed back
 * through it could be caught on its way; the server binds it to [challenge], and `/device/pair`
 * refuses it without the [verifier] behind that, which never leaves this app. That is OAuth's PKCE
 * (RFC 7636, S256), for the same reason.
 */
class BrowserSignIn private constructor(val url: String, val verifier: String) {

    /** The verifier is the secret the whole exchange rests on; it has no business in a log line. */
    override fun toString(): String = "BrowserSignIn($url, …)"

    companion object {
        const val PATH = "/device/connect"

        private const val VERIFIER_BYTES = 32

        /** Starts a sign-in at [address], naming the device [deviceName] on the server's page. */
        fun start(
            address: ServerAddress,
            deviceName: String,
            random: SecureRandom = SecureRandom(),
        ): BrowserSignIn {
            val verifier = ByteArray(VERIFIER_BYTES).also(random::nextBytes).let(::base64Url)
            val url =
                address.origin +
                    address.pathPrefix +
                    PATH +
                    "?name=" +
                    URLEncoder.encode(deviceName, Charsets.UTF_8).replace("+", "%20") +
                    "&challenge=" +
                    challenge(verifier)

            return BrowserSignIn(url, verifier)
        }

        /** `base64url(SHA-256(verifier))`, unpadded: 43 characters, as the server checks. */
        fun challenge(verifier: String): String =
            base64Url(
                MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
            )

        private fun base64Url(bytes: ByteArray): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
