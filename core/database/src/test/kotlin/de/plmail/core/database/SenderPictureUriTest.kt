package de.plmail.core.database

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The image loader's name for a sender picture. An account key holds the server's address, `:` and
 * `/` and all, so both halves have to come back out exactly as they went in.
 */
class SenderPictureUriTest {

    private val account = "https://nas.local:8443|u1"
    private val path = "/jmap/sender-picture/c1-4ef8f40d49c1"

    @Test
    fun `account and path survive the round trip`() {
        assertEquals(account to path, SenderPictureUri.parse(SenderPictureUri.of(account, path)))
    }

    @Test
    fun `anything that is not one of ours is not read as one`() {
        assertNull(SenderPictureUri.parse("https://example.com/picture.png"))
        assertNull(SenderPictureUri.parse("plmail-sender://picture?account=a"))
        assertNull(SenderPictureUri.parse("plmail-sender://picture?path=%2Fx"))
    }

    @Test
    fun `a path that is not the server's own is refused`() {
        // The fetcher resolves the path against the account's server; an absolute
        // address would send the account's credentials somewhere else.
        assertNull(SenderPictureUri.parse(SenderPictureUri.of(account, "https://evil.example/x")))
    }
}
