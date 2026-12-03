package de.plmail.core.database

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * How a sender picture is named to the image loader: the account it belongs to and the server's
 * path for it, as one string.
 *
 * Here because both sides of the image loader need it and see this module — the avatar that asks
 * for a picture in `:core:ui`, and the fetcher in `:core:data` that knows how to reach the server.
 * The account is part of it because the path is the server's, and the server is the account's.
 */
object SenderPictureUri {
    const val SCHEME = "plmail-sender"

    fun of(accountKey: String, path: String): String =
        "$SCHEME://picture?account=${encode(accountKey)}&path=${encode(path)}"

    /** The account and the path, or null when [uri] is not one of these. */
    fun parse(uri: String): Pair<String, String>? {
        val parsed = runCatching { URI(uri) }.getOrNull() ?: return null
        if (parsed.scheme != SCHEME) return null

        val parts =
            parsed.rawQuery.orEmpty().split('&').associate {
                it.substringBefore('=') to decode(it.substringAfter('=', ""))
            }
        val account = parts["account"]?.takeIf { it.isNotEmpty() } ?: return null
        val path = parts["path"]?.takeIf { it.startsWith("/") } ?: return null

        return account to path
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun decode(value: String) = URLDecoder.decode(value, "UTF-8")
}
