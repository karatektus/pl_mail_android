package de.plmail.jmap.client

import de.plmail.jmap.testing.RecordingTransport
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * Signing in through the browser (#187): the page the app opens, and the secret it keeps back for
 * the code the browser hands over.
 */
class BrowserSignInTest {

    private val address =
        (ServerAddress.parse("https://nas.local/plmail") as ParsedAddress.Valid).address

    @Test
    fun `the challenge is unpadded base64url of the verifier's SHA-256`() {
        // Computed apart from this code, the way the server checks it:
        // printf %s <verifier> | openssl dgst -sha256 -binary | base64 | tr '+/' '-_' | tr -d =
        assertEquals(
            "tQDLZppdLfjj5TiRndIqxBDbZjMmE_B-AFBSH3C35mE",
            BrowserSignIn.challenge("dBjftJeZ4CVP-mJ92K9KHRcCOLX5DZAcvDXfj4UKPHw"),
        )
    }

    @Test
    fun `the page is the server's, under its path, naming the device and carrying the challenge`() {
        val signIn = BrowserSignIn.start(address, "Pixel 8 & co")

        assertTrue(
            signIn.url.startsWith(
                "https://nas.local/plmail/device/connect?name=Pixel%208%20%26%20co&challenge="
            ),
            signIn.url,
        )
        assertEquals(
            BrowserSignIn.challenge(signIn.verifier),
            signIn.url.substringAfter("challenge="),
        )
        assertEquals(43, signIn.url.substringAfter("challenge=").length)
    }

    @Test
    fun `the verifier stays in the app`() {
        val signIn = BrowserSignIn.start(address, "Pixel 8")

        assertFalse(signIn.verifier in signIn.url)
        assertFalse(signIn.verifier in signIn.toString())
    }

    @Test
    fun `every sign-in makes a verifier of its own`() {
        val random = SecureRandom()

        assertNotEquals(
            BrowserSignIn.start(address, "Pixel 8", random).verifier,
            BrowserSignIn.start(address, "Pixel 8", random).verifier,
        )
    }

    @Test
    fun `the code the browser hands back is redeemed with the verifier`() = runTest {
        val transport =
            RecordingTransport.alwaysReturning(
                """{"secret":"plmail_${"9f".repeat(32)}","username":"someone@example.com"}"""
            )
        val parsed = PairingUri.parse("plmail://pair?host=https%3A%2F%2Fnas.local&code=abc")

        assertIs<ParsedInvitation.Valid>(parsed)
        DevicePairingClient(transport)
            .redeem(parsed.invitation.copy(verifier = "the-secret"), "Pixel 8")

        assertTrue(transport.lastBody!!.contains("\"verifier\":\"the-secret\""), transport.lastBody)
        assertFalse("the-secret" in parsed.invitation.copy(verifier = "the-secret").toString())
    }

    @Test
    fun `a scanned code sends no verifier at all`() = runTest {
        val transport =
            RecordingTransport.alwaysReturning(
                """{"secret":"plmail_${"9f".repeat(32)}","username":"someone@example.com"}"""
            )
        val parsed = PairingUri.parse("plmail://pair?host=https%3A%2F%2Fnas.local&code=abc")

        assertIs<ParsedInvitation.Valid>(parsed)
        DevicePairingClient(transport).redeem(parsed.invitation, "Pixel 8")

        assertFalse(transport.lastBody!!.contains("verifier"), transport.lastBody)
    }
}
