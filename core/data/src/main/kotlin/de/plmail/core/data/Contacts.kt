package de.plmail.core.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.datastore.CredentialStore
import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.contacts.AddressBook
import de.plmail.jmap.contacts.CardPhoto
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.contacts.ContactDraft
import de.plmail.jmap.methods.AddressBookGet
import de.plmail.jmap.methods.ContactCardGet
import de.plmail.jmap.methods.ContactCardQuery
import de.plmail.jmap.methods.ContactCardSet
import de.plmail.jmap.methods.ContactDuplicates
import de.plmail.jmap.methods.ContactMerge
import de.plmail.jmap.methods.ContactMergeUndo
import de.plmail.jmap.methods.ContactReferenceEmails
import de.plmail.jmap.methods.DuplicatePair
import de.plmail.jmap.methods.EmailGet
import de.plmail.jmap.methods.ReferenceEmail
import de.plmail.jmap.methods.SetError
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.ContactId
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.JmapError
import de.plmail.jmap.protocol.RequestBuilder
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The user's address book as the contacts screen draws it: the books, and every card in them.
 *
 * [cards] are in name order, the order the web's list uses.
 */
data class ContactBook(val books: List<AddressBook>, val cards: List<ContactCard>) {

    val sorted: List<ContactCard> =
        cards.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName })

    fun book(id: String?): AddressBook? = books.firstOrNull { it.id == id }

    /** Whether [card] may be changed: a card in a read-only book is shown and never written. */
    fun mayWrite(card: ContactCard): Boolean = book(card.addressBookId)?.mayWrite == true

    /**
     * The books a new contact can go in, the default first.
     *
     * plMail's own is among them only while it is the default. With **Only save to synced address
     * books** on (#267) the server gives that to another book, or to none, and refuses new contacts
     * in this one; `mayWrite` stays true because the contacts already there can still be changed.
     */
    val writable: List<AddressBook>
        get() =
            books
                .filter { it.mayWrite && (it.id != LOCAL_BOOK || it.isDefault) }
                .sortedWith(compareBy({ !it.isDefault }, { it.sortOrder }))

    /** Whether new contacts have nowhere to go until a synced address book that takes them. */
    val needsSyncedBook: Boolean
        get() = writable.isEmpty() && books.any { it.id == LOCAL_BOOK }

    fun card(id: ContactId): ContactCard? = cards.firstOrNull { it.id == id }

    companion object {
        /** The id the server gives plMail's own book, the one no sync stands behind. */
        const val LOCAL_BOOK = "plmail"
    }

    /** The contact with [address] among their emails — the reader's "open the sender" — if any. */
    fun byAddress(address: String): ContactCard? = sorted.firstOrNull { it.hasAddress(address) }

    fun search(query: String): List<ContactCard> = sorted.filter { it.matches(query) }
}

/** An email's account (its key in this app) and conversation: enough to open it. */
data class MailLocation(val accountKey: String, val threadId: String)

/** What a write came back with. */
sealed interface ContactWrite {
    data class Saved(val id: ContactId) : ContactWrite

    /** Refused, with the server's own words when it gave some. */
    data class Refused(val error: SetError) : ContactWrite
}

/**
 * Contacts over JMAP (#117): RFC 9610's address books and cards, and plMail's own duplicates, merge
 * and the mail exchanged with somebody.
 *
 * **Kept in memory, not in Room.** An address book is a few hundred cards without their photos, a
 * few hundred kilobytes, and one `ContactCard/get` per screen opening keeps it as fresh as the web
 * without a change log to follow; a contact typed in on the web a minute ago is there the next time
 * the screen opens. Search runs over the cards here, because `ContactCard/query` on plMail filters
 * by book and nothing else.
 *
 * **Every account that serves cards is read** (#158): since pl_mail#923 each book is published
 * under the account that owns it — plMail's own under `local`, a CardDAV connection's under `c<id>`
 * — and every other account answers `notFound` for its cards. Which account each book and card came
 * from is remembered at the read, and every later call about one goes there.
 *
 * **Photos** are not in the list's answer — each is a `data:` URI inside its card — and are fetched
 * per card as the list draws them, batched into one request per screenful by [photo], and kept on
 * disk by card id and `updated`, which moves whenever the card does.
 */
@Singleton
class ContactsRepository
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val database: PlMailDatabase,
    private val clients: AccountClients,
    private val credentials: CredentialStore,
    @param:ApplicationScope private val scope: CoroutineScope,
) {

    private val _book = MutableStateFlow<ContactBook?>(null)

    /** The book as last read, or null before the first read. */
    val book: StateFlow<ContactBook?> = _book.asStateFlow()

    private val loading = Mutex()

    /** The account each book was read from, as of the last read. Ids are unique per server. */
    @Volatile private var bookOwners: Map<String, AccountId> = emptyMap()

    /** The account each card was read from, as of the last read. */
    @Volatile private var cardOwners: Map<ContactId, AccountId> = emptyMap()

    /**
     * Whether the server serves contacts as RFC 9610, which decides whether the drawer has a
     * Contacts row and the reader offers the sender as one. Asked again when the connection or the
     * accounts change, as for templates.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun isAvailable(): Flow<Boolean> =
        combine(credentials.connection, database.accounts().observeAll()) { connection, accounts ->
                connection?.address?.discoveryUrl to accounts.map { it.uid }
            }
            .distinctUntilChanged()
            .transformLatest {
                emit(
                    runCatching {
                            clients.current()?.session()?.contactCardsAccounts?.isNotEmpty() == true
                        }
                        .getOrDefault(false)
                )
            }
            .onStart { emit(false) }
            .distinctUntilChanged()

    /** Reads the whole book again and publishes it in [book]. */
    suspend fun refresh(): ContactBook = loading.withLock {
        val (client, accounts) = connection()
        val max = client.session().core.maxObjectsInGet.coerceAtLeast(1)
        val maxCalls = client.session().core.maxCallsInRequest.coerceAtLeast(1)
        val books = mutableListOf<AddressBook>()
        val cards = mutableListOf<ContactCard>()
        val readBooks = mutableMapOf<String, AccountId>()
        val readCards = mutableMapOf<ContactId, AccountId>()

        for (account in accounts) {
            val first = request(client)
            val bookCall = first.add(AddressBookGet(account))
            val query = first.add(ContactCardQuery(account))
            val answered = client.send(first)
            val ids = answered.result(query).ids

            answered.result(bookCall).list.forEach {
                books += it
                readBooks[it.id] = account
            }

            // ContactCard/get refuses more than maxObjectsInGet ids rather than answering a part,
            // so a large book is read in that many at a time.
            ids.chunked(max).chunked(maxCalls).forEach { chunks ->
                val request = request(client)
                val gets = chunks.map {
                    request.add(ContactCardGet(account, it, ContactCard.LIST_PROPERTIES))
                }
                val results = client.send(request)
                gets.forEach { get ->
                    results.result(get).list.forEach {
                        cards += it
                        readCards[it.id] = account
                    }
                }
            }
        }

        bookOwners = readBooks
        cardOwners = readCards

        ContactBook(books, cards).also { _book.value = it }
    }

    /** One card with everything in it, the photo included, or null when it is gone. */
    suspend fun full(id: ContactId): ContactCard? {
        val (client, accounts) = connection()
        val account = cardOwners[id] ?: accounts.first()
        val request = request(client)
        val get = request.add(ContactCardGet(account, listOf(id)))

        return client.send(request).result(get).list.firstOrNull()
    }

    /** Creates a contact in [addressBookId]. */
    suspend fun create(draft: ContactDraft, addressBookId: String): ContactWrite =
        write(bookOwners[addressBookId]) { account ->
            ContactCardSet(account, create = mapOf(NEW to draft.toCreate(addressBookId)))
        }

    /** Changes [original] into [draft], sending only what changed. */
    suspend fun update(original: ContactCard, draft: ContactDraft): ContactWrite {
        val patch = draft.toUpdate(original)
        if (patch.isEmpty()) return ContactWrite.Saved(original.id)

        val owner = cardOwners[original.id] ?: bookOwners[original.addressBookId]

        return write(owner) { account ->
                ContactCardSet(account, update = mapOf(original.id to patch))
            }
            .also { if (it is ContactWrite.Saved) forgetPhoto(original.id) }
    }

    /** Moves the contact to the bin, as deleting one on the web does. */
    suspend fun delete(id: ContactId): ContactWrite =
        write(cardOwners[id]) { account ->
            ContactCardSet(account, destroy = listOf(id))
        }

    /** Sends [method] to [owner], the account the book or card was read from, else the primary. */
    private suspend fun write(
        owner: AccountId?,
        method: (AccountId) -> ContactCardSet,
    ): ContactWrite {
        val (client, accounts) = connection()
        val account = owner ?: accounts.first()
        val request = request(client)
        val set = request.add(method(account))
        val result = client.send(request).result(set)

        result.refusal?.let {
            return ContactWrite.Refused(it)
        }

        val id = result.created[NEW]?.id
        refreshQuietly()

        return ContactWrite.Saved(id ?: ContactId(""))
    }

    /** The mail exchanged with [id], newest first. */
    suspend fun referenceEmails(id: ContactId): List<ReferenceEmail> {
        val (client, account) = everyBook()
        val request = request(client)
        val call = request.add(ContactReferenceEmails(account, id))

        return client.send(request).result(call).list
    }

    /**
     * Where one of [referenceEmails] lives: its account and conversation, so a tap can open it.
     *
     * The server names the email and not its account, so the cache is asked first, and otherwise
     * every account at once in one request, for the conversation of an email by that id. Null when
     * no account has it — deleted since the list was read.
     */
    suspend fun conversationOf(emailId: String): MailLocation? {
        database.emails().anyWithThread(emailId)?.let { cached ->
            return MailLocation(cached.accountKey, requireNotNull(cached.threadId))
        }

        val client = clients.current() ?: return null
        val accounts = database.accounts().all()
        if (accounts.isEmpty()) return null

        val request =
            RequestBuilder(
                using = Capability.USING_MAIL,
                maxCallsInRequest = client.session().core.maxCallsInRequest,
            )
        val calls = accounts.map { account ->
            account to
                request.add(
                    EmailGet(
                        AccountId(account.accountId),
                        ids = listOf(EmailId(emailId)),
                        properties = listOf("id", "threadId"),
                    )
                )
        }
        val response = client.send(request)

        return calls.firstNotNullOfOrNull { (account, call) ->
            runCatching { response.result(call) }
                .getOrNull()
                ?.list
                ?.firstOrNull()
                ?.threadId
                ?.let { MailLocation(account.uid, it.value) }
        }
    }

    /** The pairs the server takes for one person. */
    suspend fun duplicates(): List<DuplicatePair> {
        val (client, account) = everyBook()
        val request = request(client)
        val call = request.add(ContactDuplicates(account))

        return client.send(request).result(call).pairs
    }

    /** Folds [mergeIds] into [keepId]; the answer is what [undoMerge] takes. */
    suspend fun merge(keepId: ContactId, mergeIds: List<ContactId>): String {
        val (client, account) = everyBook()
        val request = request(client)
        val call = request.add(ContactMerge(account, keepId, mergeIds))
        val record = client.send(request).result(call).mergeRecordId

        forgetPhoto(keepId)
        refreshQuietly()

        return record
    }

    /** Puts back what a merge folded away. The merged contacts come back under new ids. */
    suspend fun undoMerge(mergeRecordId: String) {
        val (client, account) = everyBook()
        val request = request(client)
        request.add(ContactMergeUndo(account, mergeRecordId)).let {
            client.send(request).result(it)
        }
        refreshQuietly()
    }

    // ── Photos ────────────────────────────────────────────────────────────

    private val photoDirectory by lazy { File(context.cacheDir, PHOTO_DIRECTORY) }
    private val pending = mutableMapOf<ContactId, CompletableDeferred<CardPhoto?>>()
    private val pendingLock = Mutex()

    /**
     * [id]'s photo as of [updated], or null when it has none.
     *
     * From disk when this version was fetched before. Otherwise the ids asked for within a moment
     * of each other — a screenful of list rows — go to the server as one `ContactCard/get` for
     * their `media`.
     */
    suspend fun photo(id: ContactId, updated: String?): CardPhoto? =
        withContext(Dispatchers.IO) {
            val file = File(photoDirectory, photoName(id, updated))
            val none = File(photoDirectory, photoName(id, updated) + ".none")

            if (none.isFile) return@withContext null
            if (file.isFile) {
                val type = File(file.path + ".type").takeIf { it.isFile }?.readText()
                return@withContext CardPhoto(file.readBytes(), type ?: "image/jpeg")
            }

            val photo = batched(id)

            photoDirectory.mkdirs()
            if (photo == null) {
                none.writeText("")
            } else {
                val partial = File(file.path + ".partial")
                partial.writeBytes(photo.bytes)
                File(file.path + ".type").writeText(photo.mediaType)
                partial.renameTo(file)
            }

            photo
        }

    private suspend fun batched(id: ContactId): CardPhoto? {
        val (deferred, first) =
            pendingLock.withLock {
                pending[id]?.let { it to false }
                    ?: CompletableDeferred<CardPhoto?>()
                        .also { pending[id] = it }
                        .let { it to (pending.size == 1) }
            }

        if (first) {
            scope.launch {
                delay(PHOTO_BATCH_WINDOW_MILLIS)
                val batch = pendingLock.withLock { pending.toMap().also { pending.clear() } }

                runCatching {
                    val (client, accounts) = connection()
                    batch.keys
                        .groupBy { cardOwners[it] ?: accounts.first() }
                        .forEach { (account, ofAccount) ->
                            ofAccount.chunked(PHOTO_BATCH_SIZE).forEach { ids ->
                                val request = request(client)
                                val get = request.add(ContactCardGet(account, ids, listOf("media")))
                                val found =
                                    client.send(request).result(get).list.associateBy { it.id }
                                ids.forEach { batch[it]?.complete(found[it]?.photo) }
                            }
                        }
                }
                    .onFailure { error -> batch.values.forEach { it.completeExceptionally(error) } }
            }
        }

        return deferred.await()
    }

    private fun forgetPhoto(id: ContactId) {
        val prefix = photoPrefix(id)
        photoDirectory.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
    }

    private fun photoPrefix(id: ContactId): String = hash(id.value).take(16) + "-"

    private fun photoName(id: ContactId, updated: String?): String =
        photoPrefix(id) + hash(updated.orEmpty()).take(16)

    private fun hash(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") {
            "%02x".format(it)
        }

    // ── Plumbing ──────────────────────────────────────────────────────────

    /**
     * Reads the book again before a write is reported done, so the page that opens on a contact
     * just made finds it. A failed read keeps the book as it was; the next screen opening reads it.
     */
    private suspend fun refreshQuietly() {
        runCatching { refresh() }
    }

    /** The client and every account that serves cards, the primary first; never empty. */
    private suspend fun connection(): Pair<JmapClient, List<AccountId>> {
        val client = clients.current() ?: throw JmapError.NotAuthenticated("Not connected.")
        val accounts =
            client.session().contactCardsAccounts.ifEmpty {
                throw JmapError.MalformedResponse("This server does not serve contacts.")
            }

        return client to accounts
    }

    /**
     * Where plMail's own contact methods go — duplicates, merge, the mail exchanged with somebody.
     * They span every book the user has, so any account answers; the primary is asked.
     */
    private suspend fun everyBook(): Pair<JmapClient, AccountId> =
        connection().let { (client, accounts) -> client to accounts.first() }

    private suspend fun request(client: JmapClient) =
        RequestBuilder(
            using = Capability.USING_CONTACT_CARDS,
            maxCallsInRequest = client.session().core.maxCallsInRequest,
        )

    private companion object {
        const val NEW = "new"
        const val PHOTO_DIRECTORY = "contact-photos"
        const val PHOTO_BATCH_WINDOW_MILLIS = 60L
        const val PHOTO_BATCH_SIZE = 50
    }
}
