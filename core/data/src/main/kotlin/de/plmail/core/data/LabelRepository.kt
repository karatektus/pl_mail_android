package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.jmap.methods.LabelGroupApply
import de.plmail.jmap.methods.LabelGroupSet
import de.plmail.jmap.methods.MailboxGet
import de.plmail.jmap.methods.MailboxPatch
import de.plmail.jmap.methods.MailboxSet
import de.plmail.jmap.methods.NewMailbox
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.MailboxId
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The label list, and the four things that can be done to it.
 *
 * Reads come from the cache and are therefore instant and offline-capable; writes go straight to
 * the server and re-read that account's mailboxes afterwards. That asymmetry is deliberate and is
 * not the local-first pattern the mail actions use: creating a label is not an operation with an
 * obvious local answer, because the id the server assigns is what every subsequent apply has to be
 * addressed to. Guessing one and reconciling later would mean a label the user could tick before it
 * existed.
 */
@Singleton
class LabelRepository
@Inject
constructor(
    private val database: PlMailDatabase,
    private val clients: AccountClients,
    private val mail: MailRepository,
    private val accounts: AccountsRepository,
    /** The rows of the merged label list, which a made, renamed or deleted label moves (#293). */
    private val labelGroups: LabelGroupRefresh = LabelGroupRefresh {},
) : KnownLabels {

    /** Every label the user has, collapsed across accounts and in sidebar order. */
    fun observeLabels(): Flow<List<Label>> =
        combine(database.mailboxes().observeAll(), database.accounts().observeAll()) {
                mailboxes,
                accounts ->
                // Counted in emails where the user reads single emails (#106).
                mailboxes.asLabels(inEmails = accounts.inEmails())
            }
            .distinctUntilChanged()

    /** [observeLabels] with Starred among them (#224): every place mail can be browsed. */
    fun observePlaces(): Flow<List<Label>> = observeLabels().map { it.withStarred() }

    /**
     * The person's own labels. Those of a mailbox shared with them (#193) are listed under it, by
     * [observeLabelsByAccount]: its Sent and its labels are somebody else's.
     *
     * Except where the server puts a shared mailbox's label in a row of the merged list (#293): it
     * does so while the mailbox is in one of the person's inboxes and its "Show its labels" is on,
     * and the row then opens that mailbox's mail too, as on the web.
     */
    fun observeOwnLabels(): Flow<List<Label>> =
        combine(database.mailboxes().observeAll(), database.accounts().observeAll()) {
                mailboxes,
                accounts ->
                val shared = accounts.filter { it.isShared }.map { it.uid }.toSet()
                val apart =
                    accounts
                        .takeIf { all -> all.any { it.labelsApart } }
                        ?.associate { it.uid to it.name }

                mailboxes
                    .filter { it.accountKey !in shared || it.groupId != null }
                    .asLabels(inEmails = accounts.inEmails(), apart = apart)
            }
            .distinctUntilChanged()

    /**
     * Each row of the merged label list as its labels, one per account, by row id (#293): what the
     * row dialog lists, each to be edited on its own.
     */
    fun observeRowMembers(): Flow<Map<String, List<Label>>> =
        combine(database.mailboxes().observeAll(), database.accounts().observeAll()) {
                mailboxes,
                accounts ->
                mailboxes
                    .filter { it.groupId != null }
                    .asLabels(
                        includeHidden = true,
                        apart = accounts.associate { it.uid to it.name },
                    )
                    .groupBy { it.groupId.orEmpty() }
            }
            .distinctUntilChanged()

    /**
     * The person's own colour for a row, null for the labels' own, and whether it is hidden: what
     * `LabelGroup/set` keeps, for them alone (#293).
     */
    suspend fun setRowLook(row: Label, color: String?, hidden: Boolean) {
        val groupId = row.groupId ?: return
        val accountKey = row.bindings.firstOrNull()?.accountKey ?: error(NO_ACCOUNT)
        val account = database.accounts().byUid(accountKey) ?: error(NO_ACCOUNT)
        val client = clients.forAccount(accountKey) ?: error(NO_ACCOUNT)

        val request = RequestBuilder(using = Capability.USING_LABEL_GROUPS)
        val handle =
            request.add(
                LabelGroupSet(
                    AccountId(account.accountId),
                    groupId,
                    myColor = color,
                    setsColor = true,
                    isHidden = hidden,
                )
            )
        val answer = client.send(request).result(handle)

        answer.notUpdated[groupId]?.let { error(it.description ?: it.type) }
        labelGroups.refresh()
    }

    /** The inbox of each of the person's own accounts, as a list of that account alone. */
    fun observeAccountInboxes(): Flow<List<Label>> =
        combine(database.mailboxes().observeAll(), database.accounts().observeAll()) {
                mailboxes,
                accounts ->
                accounts
                    .filterNot { it.isShared }
                    .mapNotNull { mailboxes.inboxOf(it.uid, accounts.inEmails()) }
            }
            .distinctUntilChanged()

    /** The places [targets] can be moved between: a shared mailbox's mail stays in it. */
    suspend fun placesFor(targets: List<ActionTarget>): List<Label> {
        val within = targets.map { it.accountKey }.toSet()
        val isShared = database.accounts().all().any { it.isShared && it.uid in within }

        return if (!isShared) observeOwnLabels().first()
        else database.mailboxes().observeAll().first().filter { it.accountKey in within }.asLabels()
    }

    /** Whether the person may make labels at all, by policy (#193). */
    fun observeMayCreate(): Flow<Boolean> =
        database
            .accounts()
            .observeAll()
            .map { accounts -> accounts.isEmpty() || accounts.any { it.mayCreateLabels } }
            .distinctUntilChanged()

    /**
     * The labels the user made that [targets] can wear, for the label sheet (#211).
     *
     * One hidden from the sidebar on the web is among them. The reader shows it as a chip all the
     * same, and a sheet that left it out was the one place it could not be taken off again.
     */
    suspend fun labelsFor(targets: List<ActionTarget>): List<Label> {
        val accounts = targets.map { it.accountKey }.toSet()

        // A row of the merged list is offered whether or not the account has a label of it yet
        // (#293): Label as makes one there.
        return database.mailboxes().observeAll().first().asLabels(includeHidden = true).filter {
            label ->
            !label.isSystem &&
                (label.bindings.any { it.accountKey in accounts } || label.groupId != null)
        }
    }

    /**
     * Each account's own labels, where the user lists them under their account (#108), in the
     * accounts' order; null where they list one merged set, and the drawer draws it as before.
     */
    fun observeLabelsByAccount(): Flow<List<AccountLabels>?> =
        combine(database.mailboxes().observeAll(), database.accounts().observeAll()) {
                mailboxes,
                accounts ->
                val (shared, own) = accounts.sortedBy { it.sortIndex }.partition { it.isShared }
                val listed = own.filter { it.labelsByAccount }

                if (listed.isEmpty() && shared.isEmpty()) {
                    null
                } else {
                    mailboxes.asLabelsByAccount(
                        listed.map { it.uid to it.name },
                        inEmails = accounts.inEmails(),
                    ) +
                        shared.map {
                            mailboxes.foldersOf(it.uid, it.name, inEmails = accounts.inEmails())
                        }
                }
            }
            .distinctUntilChanged()

    /** The person's own accounts whose labels are listed under them (#108). */
    fun observeAccountsListingLabels(): Flow<Set<String>> =
        database
            .accounts()
            .observeAll()
            .map { accounts ->
                accounts.filter { !it.isShared && it.labelsByAccount }.map { it.uid }.toSet()
            }
            .distinctUntilChanged()

    /**
     * Whether this server classifies mail into inbox categories, so far as this device can tell.
     *
     * There is no capability to ask for: the category is a plMail extension on `Thread` rather than
     * a `using` URN, so the only honest signal is whether any synced conversation carries one. That
     * makes the sidebar's category group appear on a server that has the feature and stay away on
     * one that does not, which is the behaviour that matters — five permanently empty destinations
     * would be worse than none, and this app has to keep working against a plMail older than the
     * extension.
     *
     * **And whether the user wants them.** The web lets somebody switch the tabs off and read the
     * inbox as one list; the categories are still served then, because mail is still filed in the
     * background, so the cache alone would go on saying yes. Where the user said no this answers
     * no, and everything that reads it — the drawer, the title over Primary, the notification
     * switches — falls back to the one-list shape a server without a classifier has.
     */
    fun observeHasCategories(): Flow<Boolean> =
        combine(database.threads().observeHasCategories(), database.accounts().observeAll()) {
                classifies,
                accounts ->
                classifies && accounts.wantInboxTabs()
            }
            .distinctUntilChanged()

    /**
     * The same list, once, keyed for lookup.
     *
     * What the outbox resolves a stored label key against when it drains — see [KnownLabels] for
     * why the queue holds this one method rather than the whole repository.
     */
    override suspend fun byKey(): Map<String, Label> =
        observeLabels().first().associateBy { it.key }

    /**
     * Which of [labels] are on every one of [targets], and which are on some of them.
     *
     * Two sets rather than one, because the sheet has three states to draw and "on some" is the
     * interesting one: ticking a partially-applied label must add it everywhere rather than toggle
     * it off, and a two-state checkbox cannot express the difference between "none of these five
     * conversations" and "three of these five".
     */
    suspend fun appliedTo(labels: List<Label>, targets: List<ActionTarget>): LabelSelection {
        if (targets.isEmpty()) return LabelSelection()

        val perTarget = targets.map { target ->
            val bound =
                database
                    .emails()
                    .inThread(target.accountKey, target.threadId)
                    .flatMap { it.mailboxIds.split(",") }
                    .filter { it.isNotBlank() }
                    .toSet()

            labels
                .filter { label ->
                    label.bindings.any {
                        it.accountKey == target.accountKey && it.mailboxId in bound
                    }
                }
                .map { it.key }
                .toSet()
        }

        val all = perTarget.reduce { a, b -> a intersect b }
        val any = perTarget.reduce { a, b -> a union b }

        return LabelSelection(onAll = all, onSome = any - all)
    }

    /**
     * Creates a label in the first account.
     *
     * One account rather than all of them. A label is user-scoped on the server, so creating it
     * once is enough for it to exist — but the *binding* that makes it usable is per account, and a
     * client cannot create a binding it was not given. Fanning the create out across accounts
     * instead would risk creating several distinct labels that merely share a name, which is the
     * exact failure collapsing on `labelId` exists to prevent.
     *
     * The account is the first in the user's own order rather than one the dialog asks about,
     * because for almost everyone there is only one and the question would be noise. With several,
     * this is the limitation to revisit.
     */
    suspend fun create(name: String, color: String? = null, parent: Label? = null): MailboxId {
        // The user's order, not the session's. `sortIndex` is the server's
        // answer and the arrows on the accounts screen do not touch it — the
        // whole point of that screen is that "my main mailbox" is a decision
        // this device holds, and creating a label somewhere else would be the
        // most visible way of ignoring it.
        val accountKey = accounts.primary()?.uid ?: error(NO_ACCOUNT)

        return createIn(accountKey, name, color, parent)
    }

    suspend fun createIn(
        accountKey: String,
        name: String,
        color: String? = null,
        parent: Label? = null,
    ): MailboxId {
        val account = database.accounts().byUid(accountKey) ?: error(NO_ACCOUNT)
        val client = clients.forAccount(accountKey) ?: error(NO_ACCOUNT)

        val request = RequestBuilder()
        val handle =
            request.add(
                MailboxSet(
                    accountId = AccountId(account.accountId),
                    create =
                        mapOf(
                            CREATION_ID to
                                NewMailbox(
                                    name = name,
                                    parentId = parent?.bindings?.bindingIn(accountKey),
                                    // Refused with `invalidProperties` if the
                                    // server does not know the token, and the
                                    // label is then not created at all -- which
                                    // is why the picker offers the server's own
                                    // vocabulary rather than a colour wheel.
                                    color = color,
                                )
                        ),
                )
            )

        val result = client.send(request).result(handle)

        result.notCreated[CREATION_ID]?.let { error(it.description ?: it.type) }

        val created = result.created[CREATION_ID]?.id ?: error("The server created no label.")

        refresh(accountKey)

        return created
    }

    /**
     * Renames and recolours a label everywhere it is bound.
     *
     * Every binding, not just the first: the name lives on the label rather than on the binding, so
     * one call is enough on plMail — but a server that models it per binding would otherwise leave
     * the label renamed in one account and not the others, which is precisely the state that makes
     * collapsing on name fail.
     *
     * One patch for both, because the editor is one dialog with one save button: sending them as
     * two requests would mean a rename that lands while a colour is refused, and a dialog that
     * cannot say which half happened.
     *
     * [name] is null for a label the server will not let anyone rename — a system role — which is
     * the case colour exists for on such a label. Inbox may be recoloured and may not be renamed,
     * and sending `name` unchanged would be refused with `forbidden` for the whole patch, taking
     * the colour with it.
     */
    suspend fun update(label: Label, name: String?, color: String?) {
        label.bindings.forEach { binding ->
            val account = database.accounts().byUid(binding.accountKey) ?: return@forEach
            val client = clients.forAccount(binding.accountKey) ?: return@forEach

            val patch = MailboxPatch.build {
                name?.let { rename(it) }
                color(color)
                // Under an account: this account's part alone (#108).
                if (label.account != null) onThisAccountOnly()
            }

            val request = RequestBuilder()
            val handle =
                request.add(
                    MailboxSet(
                        accountId = AccountId(account.accountId),
                        update = mapOf(MailboxId(binding.mailboxId) to patch),
                    )
                )

            val result = client.send(request).result(handle)

            result.notUpdated.values.firstOrNull()?.let { error(it.description ?: it.type) }

            refresh(binding.accountKey)
        }
    }

    /**
     * Deletes a label. The label, not the mail in it.
     *
     * Children first, because the server refuses a parent that still has any — `mailboxHasChild`,
     * verified against the running instance. Deepest first means a two-level delete needs no retry
     * and no explanation to the user.
     */
    suspend fun delete(label: Label, allLabels: List<Label>) {
        val doomed = descendantsOf(label, allLabels) + label

        doomed.forEach { target ->
            target.bindings.forEach { binding ->
                val account = database.accounts().byUid(binding.accountKey) ?: return@forEach
                val client = clients.forAccount(binding.accountKey) ?: return@forEach

                val request = RequestBuilder()
                val handle =
                    request.add(
                        MailboxSet(
                            accountId = AccountId(account.accountId),
                            destroy = listOf(MailboxId(binding.mailboxId)),
                        )
                    )

                val result = client.send(request).result(handle)

                result.notDestroyed.values.firstOrNull()?.let { error(it.description ?: it.type) }

                refresh(binding.accountKey)
            }
        }
    }

    /**
     * Every label under this one, deepest first.
     *
     * By path prefix rather than by walking `parentId`, because [Label] is already the collapsed
     * view and its path is the only hierarchy left in it. The trailing separator matters: without
     * it "Work" would claim "Workshop" as a child and delete it.
     */
    private fun descendantsOf(label: Label, all: List<Label>): List<Label> =
        all.filter { it.key != label.key && it.path.startsWith(label.path + "/") }
            .sortedByDescending { it.path.count { char -> char == '/' } }

    /**
     * Label as, the label taken off, or Move to a row, for mail whose account has no label of it
     * yet (#293): `LabelGroup/apply`, one call per account. The server files each email under its
     * own account's label with the row's path and makes that label where the account owns its
     * labels, so the app never picks a Mailbox it does not have.
     *
     * Online only, unlike the mail actions: what the server makes is not known until it answers.
     * For a move, [makeFolder] null asks first. An account that would need a new folder on its mail
     * server is then left alone and named in [RowFiled.folderNeeded]; ask the person, and call
     * again for those targets with true or false.
     */
    suspend fun applyRow(
        label: Label,
        targets: List<ActionTarget>,
        action: LabelGroupApply.Action,
        from: Label? = null,
        makeFolder: Boolean? = null,
    ): RowFiled {
        val groupId = label.groupId ?: return RowFiled()
        val folderNeeded = mutableListOf<ActionTarget>()
        var failure: String? = null

        targets
            .groupBy { it.accountKey }
            .forEach { (accountKey, mine) ->
                val account = database.accounts().byUid(accountKey) ?: return@forEach
                val client = clients.forAccount(accountKey) ?: return@forEach
                val emailIds =
                    mine
                        .flatMap { target ->
                            target.emailId?.let(::listOf)
                                ?: database.emails().inThread(accountKey, target.threadId).map {
                                    it.emailId
                                }
                        }
                        .distinct()
                if (emailIds.isEmpty()) return@forEach

                val request = RequestBuilder(using = Capability.USING_LABEL_GROUPS)
                val handle =
                    request.add(
                        LabelGroupApply(
                            AccountId(account.accountId),
                            groupId,
                            emailIds,
                            action,
                            fromMailboxId =
                                from
                                    ?.takeIf {
                                        action == LabelGroupApply.Action.MOVE && !it.isInbox
                                    }
                                    ?.bindings
                                    ?.firstOrNull { it.accountKey == accountKey }
                                    ?.mailboxId,
                            makeFolder =
                                makeFolder.takeIf { action == LabelGroupApply.Action.MOVE },
                        )
                    )

                try {
                    val answer = client.send(request).result(handle)
                    if (answer.folderNeeded) folderNeeded += mine
                } catch (cancellation: kotlinx.coroutines.CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    failure = error.message ?: "The server did not file the mail."
                }

                // The label the server may have made, and the rows it joins.
                runCatching { refresh(accountKey) }
            }

        return RowFiled(
            folderNeeded = folderNeeded,
            folderAccounts =
                folderNeeded
                    .map { it.accountKey }
                    .distinct()
                    .mapNotNull { database.accounts().byUid(it)?.name },
            failure = failure,
        )
    }

    /** Re-reads one account's mailboxes, so the sidebar shows what the server now has. */
    private suspend fun refresh(accountKey: String) {
        val account = database.accounts().byUid(accountKey) ?: return
        val client = clients.forAccount(accountKey) ?: return

        val request = RequestBuilder()
        val handle = request.add(MailboxGet(AccountId(account.accountId)))
        val mailboxes = client.send(request).result(handle)

        mail.replaceMailboxes(accountKey, mailboxes.list, mailboxes.state)
        runCatching { labelGroups.refresh() }
    }

    private companion object {
        const val CREATION_ID = "c1"
        const val NO_ACCOUNT = "That account is not connected."
    }
}

/**
 * Which labels are on a set of conversations.
 *
 * [onSome] is what makes bulk labelling honest. Gmail draws it as a dash rather than a tick, and
 * the distinction matters at the moment of tapping: a label on three of five conversations must
 * become a label on five, never a label on none.
 */
data class LabelSelection(
    val onAll: Set<String> = emptySet(),
    val onSome: Set<String> = emptySet(),
)

/**
 * What [LabelRepository.applyRow] left undone: the mail whose account needs a new folder before it
 * can be moved ([folderNeeded], on accounts named [folderAccounts]), and the server's words where a
 * call failed.
 */
data class RowFiled(
    val folderNeeded: List<ActionTarget> = emptyList(),
    val folderAccounts: List<String> = emptyList(),
    val failure: String? = null,
)
