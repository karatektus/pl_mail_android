package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.core.datastore.CredentialStore
import de.plmail.jmap.methods.NewTemplateFolder
import de.plmail.jmap.methods.SetError
import de.plmail.jmap.methods.Template
import de.plmail.jmap.methods.TemplateFields
import de.plmail.jmap.methods.TemplateFolder
import de.plmail.jmap.methods.TemplateFolderGet
import de.plmail.jmap.methods.TemplateFolderSet
import de.plmail.jmap.methods.TemplateGet
import de.plmail.jmap.methods.TemplateRecipient
import de.plmail.jmap.methods.TemplateRender
import de.plmail.jmap.methods.TemplateRendered
import de.plmail.jmap.methods.TemplateSet
import de.plmail.jmap.methods.TemplateSetResult
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.JmapMethod
import de.plmail.jmap.protocol.RequestBuilder
import de.plmail.jmap.protocol.TemplatesCapability
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.jsonPrimitive

/**
 * The mail accounts a template can be filed under, as the tree draws them: one node per account,
 * named by the account and keyed by its JMAP id, because that is what `accountId` on a template
 * holds.
 */
data class TemplateAccount(val accountKey: String, val accountId: String, val name: String)

/**
 * Everything the template screens draw, read in one request.
 *
 * Not cached on the device. The server keeps no change log for templates and pushes nothing, and a
 * user has a few dozen, so the picker and the settings screen re-read it whenever they open — which
 * is also the only way a template written in the browser a minute ago shows up here.
 */
data class TemplateLibrary(
    val templates: List<Template>,
    val folders: List<TemplateFolder>,
    val accounts: List<TemplateAccount>,
    val capability: TemplatesCapability,
) {
    /**
     * The templates offered while writing from [accountId], narrowed by [query].
     *
     * That account's own first, then the top level, then everything else: filing says where a
     * template is usually wanted, not where it is allowed, so nothing is left out. Each group is in
     * name order, which is the order the web's list uses.
     */
    fun forPicker(accountId: String?, query: String = ""): List<Template> {
        val needle = query.trim()
        val matching = templates.filter {
            needle.isEmpty() || it.name.contains(needle, ignoreCase = true)
        }

        fun rank(template: Template) =
            when {
                accountId != null && template.accountId == accountId -> 0
                template.accountId == null -> 1
                else -> 2
            }

        return matching.sortedWith(
            compareBy<Template> { rank(it) }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        )
    }

    /** The tree, as Settings draws it: top level, then one node per account. */
    fun tree(): List<TemplateNode> {
        fun contents(accountId: String?, folderId: String?): List<TemplateNode> {
            val folders =
                this.folders
                    .filter {
                        it.parentId == folderId && (folderId != null || it.accountId == accountId)
                    }
                    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                    .map { TemplateNode.Folder(it, contents(it.accountId, it.id)) }
            val templates =
                this.templates
                    .filter {
                        it.folderId == folderId && (folderId != null || it.accountId == accountId)
                    }
                    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                    .map { TemplateNode.Leaf(it) }

            return folders + templates
        }

        return contents(null, null) +
            accounts.map { TemplateNode.Account(it, contents(it.accountId, null)) }
    }

    /**
     * Where a new template or folder can be filed, in tree order: the top level, each account, and
     * every folder the user made, with how deep it sits so a list can indent it.
     */
    fun placements(): List<TemplatePlace> {
        val places = mutableListOf(TemplatePlace(accountId = null, folderId = null, depth = 0))

        fun folders(accountId: String?, parentId: String?, depth: Int) {
            folders
                .filter {
                    it.parentId == parentId && (parentId != null || it.accountId == accountId)
                }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                .forEach {
                    places += TemplatePlace(it.accountId, it.id, depth, it.name)
                    folders(it.accountId, it.id, depth + 1)
                }
        }

        folders(null, null, 1)
        accounts.forEach { account ->
            places += TemplatePlace(account.accountId, null, 0, account.name)
            folders(account.accountId, null, 1)
        }

        return places
    }
}

/** A row of the Settings tree. */
sealed interface TemplateNode {
    /** A mail account, drawn as a folder. Not an object on the server: no rename, no delete. */
    data class Account(val account: TemplateAccount, val children: List<TemplateNode>) :
        TemplateNode

    data class Folder(val folder: TemplateFolder, val children: List<TemplateNode>) : TemplateNode

    data class Leaf(val template: Template) : TemplateNode
}

/**
 * A spot in the tree. [name] is the folder's or the account's, and null for the top level; [depth]
 * is how far a list indents it.
 */
data class TemplatePlace(
    val accountId: String?,
    val folderId: String?,
    val depth: Int,
    val name: String? = null,
)

/** What a write came back with. */
sealed interface TemplateWrite {
    /** Stored, under [id]; [htmlBody] is what the server kept when it changed what was sent. */
    data class Saved(val id: String, val htmlBody: String? = null) : TemplateWrite

    /** Refused, with the server's own words when it gave some. */
    data class Refused(val error: SetError) : TemplateWrite
}

/**
 * Templates over JMAP (pl_mail#26). Every call goes to the server; see [TemplateLibrary] for why
 * nothing is kept here.
 */
@Singleton
class TemplateRepository
@Inject
constructor(
    private val database: PlMailDatabase,
    private val accounts: AccountsRepository,
    private val clients: AccountClients,
    private val credentials: CredentialStore,
) {

    /**
     * Whether the server offers templates, which decides whether the drawer has a Templates row.
     * Asked again when the connection or the accounts change, the way the calendar's row is — see
     * `CalendarRepository.isAvailable` for why once per collection was not enough.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun isAvailable(): Flow<Boolean> =
        combine(credentials.connection, database.accounts().observeAll()) { connection, accounts ->
                connection?.address?.discoveryUrl to accounts.map { it.uid }
            }
            .distinctUntilChanged()
            .transformLatest { emit(runCatching { capability() != null }.getOrDefault(false)) }
            .onStart { emit(false) }
            .distinctUntilChanged()

    /** The vocabulary, or null on a server without templates — where nothing here is offered. */
    suspend fun capability(): TemplatesCapability? = clients.current()?.session()?.templates

    /** The whole library, or null on a server without templates or with no connection. */
    suspend fun library(): TemplateLibrary? {
        val client = clients.current() ?: return null
        val capability = client.session().templates ?: return null
        val request = RequestBuilder(using = Capability.USING_TEMPLATES)
        val templates = request.add(TemplateGet())
        val folders = request.add(TemplateFolderGet())
        val results = client.send(request)

        return TemplateLibrary(
            templates = results.result(templates).list,
            folders = results.result(folders).list,
            accounts =
                accounts.ordered.first().map {
                    TemplateAccount(it.uid, it.accountId, it.name)
                },
            capability = capability,
        )
    }

    /**
     * [templateId] filled in for a message written from [accountKey] as [identityId], to
     * [recipient] — the first To address, when there is one.
     */
    suspend fun render(
        templateId: String,
        accountKey: String,
        identityId: String?,
        recipient: TemplateRecipient?,
    ): TemplateRendered {
        val account =
            database.accounts().byUid(accountKey) ?: error("This account is no longer connected.")
        val client =
            clients.forAccount(accountKey) ?: error("There is no connection to this server.")
        val request = RequestBuilder(using = Capability.USING_TEMPLATES)
        val render =
            request.add(TemplateRender(templateId, account.accountId, identityId, recipient))

        return client.send(request).result(render)
    }

    /** The JMAP account id of [accountKey], for filing a template under the account it is in. */
    suspend fun accountIdOf(accountKey: String): String? =
        database.accounts().byUid(accountKey)?.accountId

    /** Creates a template when [id] is null, and otherwise changes the fields [fields] names. */
    suspend fun save(id: String?, fields: TemplateFields): TemplateWrite {
        val client = clients.current() ?: error("There is no connection to this server.")
        val request = RequestBuilder(using = Capability.USING_TEMPLATES)
        val key = id ?: NEW
        val set =
            request.add(
                if (id == null) TemplateSet(create = mapOf(NEW to fields))
                else TemplateSet(update = mapOf(id to fields))
            )
        val result = client.send(request).result(set)

        result.refusal?.let {
            return TemplateWrite.Refused(it)
        }

        val echoed = if (id == null) result.created[key] else result.updated[key]

        return TemplateWrite.Saved(
            id = id ?: echoed?.get("id")?.jsonPrimitive?.content.orEmpty(),
            htmlBody = echoed?.get("htmlBody")?.jsonPrimitive?.content,
        )
    }

    suspend fun delete(id: String): TemplateWrite = write(TemplateSet(destroy = listOf(id)), id)

    suspend fun createFolder(folder: NewTemplateFolder): TemplateWrite =
        write(TemplateFolderSet(create = mapOf(NEW to folder)), NEW)

    suspend fun renameFolder(id: String, name: String): TemplateWrite =
        write(TemplateFolderSet(rename = mapOf(id to name)), id)

    /** Deletes the folder and the folders inside it. Their templates move up, and are kept. */
    suspend fun deleteFolder(id: String): TemplateWrite =
        write(TemplateFolderSet(destroy = listOf(id)), id)

    private suspend fun write(
        method: JmapMethod<TemplateSetResult>,
        key: String,
    ): TemplateWrite {
        val client = clients.current() ?: error("There is no connection to this server.")
        val request = RequestBuilder(using = Capability.USING_TEMPLATES)
        val handle = request.add(method)
        val result = client.send(request).result(handle)

        result.refusal?.let {
            return TemplateWrite.Refused(it)
        }

        return TemplateWrite.Saved(result.created[key]?.get("id")?.jsonPrimitive?.content ?: key)
    }

    private companion object {
        const val NEW = "new"
    }
}

/**
 * The recipient variables' values for one address, or empty where it cannot answer.
 *
 * **The third implementation of one rule**, kept the same as the other two on purpose: the server's
 * `TemplateRecipientFiller::values` and the web's `template_variables.js#recipientValues`. The
 * server answers it whenever a template is rendered with a recipient; this copy exists for the one
 * case it cannot reach — a recipient added to To *after* the template went in, when re-rendering
 * would throw away what the user has typed since. The examples in its test are the server's.
 *
 * - A first name is the first word of the name, or of the part after the comma when the name is
 *   written surname-first.
 * - A name that is really an address is no name.
 * - **Nothing is guessed from the address.**
 */
object TemplateRecipientValues {
    const val FIRST_NAME = "recipient.first_name"
    const val NAME = "recipient.name"
    const val EMAIL = "recipient.email"

    fun of(name: String?, email: String?): Map<String, String> {
        val trimmed = name.orEmpty().trim().takeUnless { "@" in it }.orEmpty()
        val comma = trimmed.indexOf(',')
        val given = if (comma < 0) trimmed else trimmed.substring(comma + 1).trim()
        val full = if (comma < 0) trimmed else "$given ${trimmed.substring(0, comma).trim()}".trim()

        return mapOf(
            FIRST_NAME to given.split(Regex("\\s+")).first(),
            NAME to full,
            EMAIL to email.orEmpty().trim(),
        )
    }
}
