package de.plmail.core.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.core.database.PlMailDatabase
import de.plmail.jmap.methods.EmailGet
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.RequestBuilder
import java.io.File
import java.security.MessageDigest
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sender pictures (#118, pl_mail#639): the bytes behind an email's `senderPicture` path.
 *
 * Fetched through the account's own JMAP client — the same origin, pinned transport and
 * `Authorization` header as every other request — and kept on disk by path for good, because the
 * server changes the path whenever the picture changes. A path that answers 404 has been replaced:
 * the emails carrying it are asked for again, and the rows that showed it take the new one.
 */
@Singleton
class SenderPictures
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val clients: AccountClients,
    private val database: PlMailDatabase,
    @param:ApplicationScope private val scope: CoroutineScope,
) {

    /** A picture's bytes and the type the server said they are, when it said. */
    class Picture(val bytes: ByteArray, val mimeType: String?)

    private val directory by lazy { File(context.cacheDir, DIRECTORY) }

    /** Paths whose replacement is already being asked for; a list shows one sender many times. */
    private val replacing = Collections.synchronizedSet(mutableSetOf<String>())

    /** The picture behind [path], from disk or from the server; null when there is none to show. */
    suspend fun load(accountKey: String, path: String): Picture? =
        withContext(Dispatchers.IO) {
            val name = fileName(accountKey, path)
            val file = File(directory, name)
            val type = File(directory, "$name.type")

            if (file.isFile) {
                return@withContext Picture(file.readBytes(), type.takeIf { it.isFile }?.readText())
            }

            val client = clients.forAccount(accountKey) ?: return@withContext null
            val response =
                runCatching { client.fetchPath(path) }.getOrNull() ?: return@withContext null

            when {
                response.status == NOT_FOUND -> {
                    replaced(accountKey, path)
                    null
                }
                !response.isSuccess || response.body.isEmpty() -> null
                else -> {
                    val mimeType =
                        response.headers.entries
                            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                            ?.value
                            ?.substringBefore(';')
                            ?.trim()

                    directory.mkdirs()
                    // Written beside and renamed, so a picture half-written when the process died
                    // is never read back as a whole one.
                    val partial = File(directory, "$name.partial")
                    partial.writeBytes(response.body)
                    mimeType?.let { type.writeText(it) }
                    partial.renameTo(file)

                    Picture(response.body, mimeType)
                }
            }
        }

    /**
     * Asks the server again for the emails that carried [path], and moves every row that showed it
     * to what they carry now — a new path, or null for initials.
     */
    private fun replaced(accountKey: String, path: String) {
        val key = "$accountKey\n$path"

        if (!replacing.add(key)) return

        scope.launch {
            try {
                val ids = database.emails().idsWithPicture(accountKey, path)
                val account = database.accounts().byUid(accountKey)
                val client = clients.forAccount(accountKey)
                var fresh: String? = null

                if (ids.isNotEmpty() && account != null && client != null) {
                    val request = RequestBuilder()
                    val get =
                        request.add(
                            EmailGet(
                                accountId = AccountId(account.accountId),
                                ids = ids.take(MAX_REFETCH).map(::EmailId),
                                properties = listOf("id", "senderPicture"),
                            )
                        )
                    val answered = runCatching { client.send(request).result(get).list }.getOrNull()

                    answered?.forEach {
                        database.emails().setPicture(accountKey, it.id.value, it.senderPicture)
                    }
                    fresh = answered?.firstNotNullOfOrNull { it.senderPicture }
                }

                // One sender, one picture: whatever replaced it on the emails asked about is what
                // the others with the same path get too, rows included.
                database.emails().replacePicture(accountKey, path, fresh)
                database.threads().replacePicture(accountKey, path, fresh)
            } finally {
                replacing.remove(key)
            }
        }
    }

    private fun fileName(accountKey: String, path: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest("$accountKey\n$path".toByteArray())
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val DIRECTORY = "sender-pictures"
        const val NOT_FOUND = 404
        const val MAX_REFETCH = 50
    }
}
