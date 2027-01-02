package de.plmail.jmap.protocol

import java.time.Duration
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * The Session object (RFC 8620 §2), and the root of everything.
 *
 * Every other URL the client uses is discovered from here and **must be re-read rather than derived
 * or cached across restarts**. The server generates them from the request's `Host` header, which is
 * what lets one credential work from an emulator reaching `10.0.2.2:8002` and a phone reaching
 * `nas.local` — and it is also why a client that builds `apiUrl` by appending to the address the
 * user typed silently talks to the wrong place after a reverse-proxy change.
 */
@Serializable
data class Session(
    val capabilities: Map<String, JsonObject> = emptyMap(),
    val accounts: Map<String, Account> = emptyMap(),
    val primaryAccounts: Map<String, String> = emptyMap(),
    val username: String = "",
    val apiUrl: String,
    val downloadUrl: String,
    val uploadUrl: String,
    val eventSourceUrl: String? = null,
    val state: String = "",
) {
    val core: CoreCapability
        get() = capabilities[Capability.CORE]?.let(CoreCapability::from) ?: CoreCapability()

    /**
     * Which push transports this instance can actually deliver over.
     *
     * Null means the instance publishes no push capability at all, which is a *third* state and not
     * the same as one that publishes it with nothing configured — see [PushCapability].
     */
    val push: PushCapability?
        get() = capabilities[Capability.PUSH]?.let(PushCapability::from)

    /**
     * The VAPID key needed before a Web Push subscription can be created.
     *
     * Null *or blank* means Web Push is unconfigured on this instance — the server publishes the
     * capability either way, so presence of the key is the signal, not presence of the capability.
     * Don't offer push when it is absent.
     */
    val vapidPublicKey: String?
        get() = push?.vapidPublicKey

    /** Accounts, in a stable order, keyed by their id. */
    val accountIds: List<AccountId>
        get() = accounts.keys.sorted().map(::AccountId)

    /**
     * The accounts that hold mail, in the order of [accountIds].
     *
     * Not every account does since pl_mail#923: the user's own `local` and a connection's `c<id>`
     * serve calendars, tasks or contacts and nothing else. Taken for a mailbox, such an account
     * never got a sync cursor, and a list over it was paged from the server again on every switch
     * because a missing cursor reads as a list nothing can bring up to date.
     *
     * Every account, when none declares mail: a server that leaves `accountCapabilities` empty is
     * not saying it has no mail at all.
     */
    val mailAccountIds: List<AccountId>
        get() {
            val shown = accountIds.filterNot(::isHidden)
            val declaring = shown.filter {
                Capability.MAIL in accounts.getValue(it.value).accountCapabilities
            }

            return declaring.ifEmpty { shown }
        }

    /** Whether the person put this shared mailbox away on the web (#193): shown nowhere. */
    private fun isHidden(id: AccountId): Boolean =
        account(id)?.accountCapabilities?.get(Capability.ACCOUNT)?.get("hidden")?.flag() == true

    /**
     * Whether an administrator lets this person use a feature (#193): `ai`, `templates`, `labels`,
     * `encryption`, `integrations`, `groupware`, `signature`. The server refuses its methods
     * otherwise, so what is off is not shown. Everything is on where the server names no policies.
     */
    fun allows(feature: String): Boolean =
        (capabilities[Capability.POLICIES]?.get("features") as? JsonObject)?.get(feature)?.flag() !=
            false

    fun account(id: AccountId): Account? = accounts[id.value]

    /**
     * The account the server nominates as primary for mail.
     *
     * A convenience, not a default view: plMail exposes **one JMAP account per connected mailbox**,
     * and the unified inbox — which is the product's default — is every account merged client-side.
     * Anything that reaches for only the primary is almost certainly a bug.
     */
    val primaryMailAccount: AccountId?
        get() = primaryAccounts[Capability.MAIL]?.let(::AccountId)

    /**
     * The primary account for calendars, or null on an instance without the extension.
     *
     * Only one of [calendarAccounts] since pl_mail#923, which publishes each calendar under the
     * account that owns it; an older plMail served them all from this one and answered every other
     * account with `accountNotSupportedByMethod`. Read the calendars from [calendarAccounts].
     *
     * Read from `primaryAccounts` under the calendars URN rather than reused from
     * [primaryMailAccount]. The two agree on this server, which is exactly what would let a wrong
     * assumption go unnoticed until an instance disagreed.
     */
    val primaryCalendarAccount: AccountId?
        get() =
            primaryAccounts[Capability.CALENDARS]?.takeIf { allows("groupware") }?.let(::AccountId)

    /** The account tasks are served from (#130), the calendars' on plMail. */
    val primaryTasksAccount: AccountId?
        get() = primaryAccounts[Capability.TASKS]?.takeIf { allows("groupware") }?.let(::AccountId)

    /**
     * Every account that serves calendars, the primary first (#158).
     *
     * A newer plMail (pl_mail#923) publishes each calendar under the account that owns it: a mail
     * account's under that account, a connection's under an account of its own (`c<id>`), the
     * user's own under `local`. An older one named a single account primary and refused the rest,
     * which this list reduces to: only that account declares the capability there.
     */
    val calendarAccounts: List<AccountId>
        get() = accountsWith(Capability.CALENDARS)

    /** Every account that serves tasks, the primary first (#158). */
    val tasksAccounts: List<AccountId>
        get() = accountsWith(Capability.TASKS)

    /**
     * Every account that serves RFC 9610 address books and cards, the primary first (#158), or none
     * on a server without RFC 9610.
     */
    val contactCardsAccounts: List<AccountId>
        get() =
            if (capabilities.containsKey(Capability.IETF_CONTACTS)) {
                accountsWith(Capability.IETF_CONTACTS)
            } else {
                emptyList()
            }

    private fun accountsWith(capability: String): List<AccountId> {
        // Calendars, tasks and address books are one feature to an administrator.
        if (!allows("groupware")) return emptyList()

        val declaring =
            accounts.filterValues { capability in it.accountCapabilities }.keys.map(::AccountId)
        val primary = primaryAccounts[capability]?.let(::AccountId)

        return (listOfNotNull(primary) + declaring).distinct().filterNot(::isHidden)
    }

    /**
     * The calendar limits for one account, or null when that account serves no calendars.
     *
     * Absence is the signal — the second account in a multi-mailbox login publishes no calendars
     * capability at all — so this doubles as the check for whether calendars may be asked of it.
     */
    fun calendars(id: AccountId): CalendarsCapability? =
        account(id)?.accountCapabilities?.get(Capability.CALENDARS)?.let {
            CalendarsCapability.from(it, core)
        }

    /**
     * Whether `Email/set` on this account stores the `identityId` a draft names.
     *
     * A plMail key inside the standard mail capability. It has to be asked before the key is sent:
     * a server from before it answers `invalidPatch` to an update naming a property it cannot
     * change, and the update is an autosave — the subject and body beside the identity would be
     * refused with it. Absent means no, which is every server older than the key.
     */
    fun draftsKeepIdentity(id: AccountId): Boolean =
        (account(id)?.accountCapabilities?.get(Capability.MAIL)?.get("draftIdentity")
                as? JsonPrimitive)
            ?.booleanOrNull == true

    /**
     * The domains this account may write from any address of (#246, pl_mail#1173), or null from a
     * server that does not say. Such a server does not answer `Email.replyAllCc` either.
     */
    fun catchAllDomains(id: AccountId): List<String>? =
        (account(id)?.accountCapabilities?.get(Capability.MAIL)?.get("catchAllDomains")
                as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    /** The settings the server describes, or null before v0.6.0: see [Capability.USER_SETTINGS]. */
    val userSettings: UserSettingsCapability?
        get() =
            capabilities[Capability.USER_SETTINGS]?.let {
                UserSettingsCapability((it["serverVersion"] as? JsonPrimitive)?.contentOrNull)
            }

    /**
     * Whether Delete forever may be offered (#257, pl_mail#1401): the server has `Email/purge` and
     * the person switched the Delete-now buttons on. False on a server without it.
     */
    val mayDeleteForever: Boolean
        get() =
            (capabilities[Capability.DISPOSAL]?.get("deleteNow") as? JsonPrimitive)
                ?.booleanOrNull == true

    /**
     * Whether the server shows documents and archives for the app: see
     * [Capability.ATTACHMENT_PREVIEW].
     */
    val previewsAttachments: Boolean
        get() = Capability.ATTACHMENT_PREVIEW in capabilities

    /**
     * Whether `Email/query` on this account sorts by `relevance` (#257, pl_mail#1402), read from
     * the mail capability's `emailQuerySortOptions`. False on a server from before it.
     */
    fun sortsByRelevance(id: AccountId): Boolean =
        (account(id)?.accountCapabilities?.get(Capability.MAIL)?.get("emailQuerySortOptions")
                as? JsonArray)
            ?.any { (it as? JsonPrimitive)?.contentOrNull == "relevance" } == true

    /** Whether the server keeps the person's preferences: see [Capability.PREFERENCES]. */
    val hasPreferences: Boolean
        get() = Capability.PREFERENCES in capabilities

    /**
     * Whether this account serves the reader's own inbox tabs — see [Capability.INBOX_TABS].
     *
     * Per account, because that is where the server puts it. Every account of one user answers
     * `InboxTab/get` with the same list, so asking the first one that says yes would do; asking
     * each is what keeps the state token the push names in the account it belongs to.
     */
    fun supportsInboxTabs(id: AccountId): Boolean =
        account(id)?.accountCapabilities?.containsKey(Capability.INBOX_TABS) == true

    /**
     * Whether this account answers `UnifiedInbox/get` — see [Capability.UNIFIED_INBOXES].
     *
     * Every account answers with the same inboxes, so the first one that says yes is asked.
     */
    fun supportsUnifiedInboxes(id: AccountId): Boolean =
        account(id)?.accountCapabilities?.containsKey(Capability.UNIFIED_INBOXES) == true

    /** Whether this server exposes calendars at all. */
    val supportsCalendars: Boolean
        get() = Capability.CALENDARS in capabilities && allows("groupware")

    /**
     * What this account will accept on an `EmailSubmission/set`, scheduling included.
     *
     * **Per account, not per session.** RFC 8621 §7 puts `maxDelayedSend` in `accountCapabilities`,
     * and plMail follows it — so a client that read the session-level object would find an empty
     * `{}` and conclude that no server anywhere can schedule. The defaults here are the spec's,
     * which is "cannot": an instance that says nothing about delayed send is one that does not do
     * it.
     */
    fun submission(id: AccountId): SubmissionCapability =
        account(id)
            ?.accountCapabilities
            ?.get(Capability.SUBMISSION)
            ?.let(SubmissionCapability::from) ?: SubmissionCapability()

    /**
     * The account to ask for contact suggestions.
     *
     * Unlike calendars this is a convenience rather than the whole surface — **every** account
     * answers `Contact/autocomplete` from the same user-wide address book, because a suggestion has
     * no id and therefore none of the (accountId, id) collisions that made calendars
     * single-account. So this is somewhere to ask, and any account would do.
     */
    val primaryContactsAccount: AccountId?
        get() = primaryAccounts[Capability.CONTACTS]?.let(::AccountId) ?: primaryMailAccount

    /**
     * The account the contacts screen asks (#117), or null on a server without RFC 9610 — where the
     * app has no contacts screen.
     *
     * Not [primaryContactsAccount]: this is the account of the user's own book. Books of a
     * connection are under accounts of their own since pl_mail#923; see [contactCardsAccounts].
     */
    val primaryContactCardsAccount: AccountId?
        get() =
            primaryAccounts[Capability.IETF_CONTACTS]
                ?.takeIf {
                    capabilities.containsKey(Capability.IETF_CONTACTS) && allows("groupware")
                }
                ?.let(::AccountId)

    /** The advertised autocomplete limits, or null on an instance without the extension. */
    val contacts: ContactsCapability?
        get() = capabilities[Capability.CONTACTS]?.let(ContactsCapability::from)

    /**
     * Whether the server keeps the user's notification switches (pl_mail#369). False on an older
     * server, where the switches stay on the phone.
     */
    val hasNotificationSettings: Boolean
        get() = capabilities.containsKey(Capability.NOTIFICATIONS)

    /**
     * The template vocabulary (pl_mail#26), or null on a server without templates — where the
     * composer offers none and Settings has no Templates screen.
     */
    val templates: TemplatesCapability?
        get() =
            capabilities[Capability.TEMPLATES]
                ?.takeIf { allows("templates") }
                ?.let(TemplatesCapability::from)

    /**
     * What the server already knows about how this user wants the app to look.
     *
     * Null means the instance has no appearance extension, which is a supported instance rather
     * than a broken one: the app keeps its own local choice and never calls `Appearance/get`.
     */
    val appearance: AppearanceCapability?
        get() = capabilities[Capability.APPEARANCE]?.let(AppearanceCapability::from)

    /**
     * Whether the user wants the inbox in tabs — see [AppearanceCapability.inboxTabs].
     *
     * True unless the server says false. Absent is a server older than the switch, where every
     * inbox was tabbed, and reading silence as "one list" would take the tabs away from everybody
     * on it.
     */
    val wantsInboxTabs: Boolean
        get() = appearance?.inboxTabs != false

    /**
     * The constants for end-to-end encryption, or null on an instance without it.
     *
     * Null is a supported instance: the app pairs, reads and sends as before, and shows encrypted
     * mail it cannot open as such.
     */
    val keys: KeysCapability?
        get() =
            capabilities[Capability.KEYS]
                ?.takeIf { allows("encryption") }
                ?.let(KeysCapability::from)

    /**
     * The user's pins and their choices about them (#105), or null where pinning is not offered.
     */
    val pins: PinsCapability?
        get() = capabilities[Capability.PINS]?.let(PinsCapability::from)

    /**
     * Whether the user lists labels under each account (#108, pl_mail#698). False unless the server
     * says true: a server without it lists one merged set, as every one did before it.
     */
    val labelsByAccount: Boolean
        get() =
            (capabilities[Capability.LIST_VIEW]?.get("labelsByAccount") as? JsonPrimitive)
                ?.booleanOrNull == true

    /**
     * Whether the merged label list lists each mailbox's label of a row on its own line, with the
     * account's name (#293, pl_mail#1347): the web's "apart". False unless the server says true.
     */
    val labelsApart: Boolean
        get() =
            (capabilities[Capability.LIST_VIEW]?.get("labelsApart") as? JsonPrimitive)
                ?.booleanOrNull == true

    /** Whether [id] serves the rows of the merged label list, `LabelGroup/get` (#293). */
    fun supportsLabelGroups(id: AccountId): Boolean =
        account(id)?.accountCapabilities?.containsKey(Capability.LABEL_GROUPS) == true

    /** Whether the server can save an attachment to the user's connections (#24, pl_mail#936). */
    val hasIntegrations: Boolean
        get() = Capability.INTEGRATIONS in capabilities && allows("integrations")

    /**
     * Where a connection's file previews are (#182, pl_mail#943): a template with `{integrationId}`
     * and `{fileId}`. Null on a server from before it, whose picker shows names.
     */
    val integrationThumbnailUrl: String?
        get() =
            (capabilities[Capability.INTEGRATIONS]?.get("thumbnailUrl") as? JsonPrimitive)
                ?.contentOrNullIfBlank()

    /**
     * The AI features this person may use (#184, pl_mail#946), or null on a server without them. A
     * feature switched off is absent from it, so an empty one offers nothing.
     */
    val ai: AiCapability?
        get() = capabilities[Capability.AI]?.takeIf { allows("ai") }?.let(AiCapability::from)

    /** Whether the server keeps the list of senders whose images load (#57, pl_mail#934). */
    val hasTrustedImageSenders: Boolean
        get() = Capability.REMOTE_IMAGES in capabilities

    /** The user's switch to load every message's images, on a server that has one (#57). */
    val alwaysShowImages: Boolean
        get() =
            (capabilities[Capability.REMOTE_IMAGES]?.get("alwaysShowImages") as? JsonPrimitive)
                ?.booleanOrNull == true

    /**
     * Whether lists show one row per conversation (#106). True unless the server says false: a
     * server without the extension lists conversations, as every one did before it.
     */
    val conversationView: Boolean
        get() =
            (capabilities[Capability.LIST_VIEW]?.get("conversationView") as? JsonPrimitive)
                ?.booleanOrNull != false

    /**
     * Whether [id] keeps a decrypted copy of encrypted mail on the server, which the app then has
     * to provide (`DecryptedMail/pending` and `/store`). False wherever the server does not say.
     */
    /**
     * Whether this person may share [id] with somebody else on the server (#226, pl_mail#1094): a
     * mailbox of their own, holding mail, that no administrator set up for them (`managed`), and
     * either a policy that lets them (`mailboxes.shareOwn`, true when the server leaves it out) or
     * shares already there (`shared` on the account, #231, pl_mail#1105): the web keeps its
     * *Share…* while the policy is off so they can be taken away, and so does the app.
     *
     * False on a server without the policies capability, which predates sharing altogether.
     *
     * Not hung on any team-features switch: personal shares work with team features off.
     */
    fun mayShareOwn(id: AccountId): Boolean {
        val account = account(id) ?: return false
        val policies = capabilities[Capability.POLICIES] ?: return false
        val appearance = account.accountCapabilities[Capability.ACCOUNT]

        return account.isPersonal &&
            Capability.SHARED_MAILBOX !in account.accountCapabilities &&
            Capability.MAIL in account.accountCapabilities &&
            appearance?.get("managed")?.flag() != true &&
            ((policies["mailboxes"] as? JsonObject)?.get("shareOwn")?.flag() != false ||
                appearance?.get("shared")?.flag() == true)
    }

    /**
     * Whether [id] is a mailbox of this person's own that they share with somebody (#255): others
     * can have its conversations open too. False where the server does not say.
     */
    fun isSharedWithOthers(id: AccountId): Boolean =
        account(id)?.accountCapabilities?.get(Capability.ACCOUNT)?.get("shared")?.flag() == true

    /**
     * The shared mailboxes with an encryption key of their own (#273). Mail to any other account is
     * encrypted to a key of its owner's.
     */
    val accountsWithOwnKey: Set<AccountId>
        get() =
            accountIds
                .filter {
                    account(it)?.accountCapabilities?.get(Capability.KEYS)?.get("mailboxKey") is
                        JsonObject
                }
                .toSet()

    fun keepsDecryptedMail(id: AccountId): Boolean =
        account(id)
            ?.accountCapabilities
            ?.get(Capability.KEYS)
            ?.get("keepsDecryptedMail")
            ?.let { it as? JsonPrimitive }
            ?.content
            ?.toBooleanStrictOrNull() ?: false

    /**
     * How much of one account this server has fetched so far.
     *
     * Null when the account publishes no sync capability. Absence is the signal, as with calendars
     * — "this server does not say" is not the same sentence as "this server has everything", which
     * is a completed backfill.
     */
    fun syncWindow(id: AccountId): SyncWindow? =
        account(id)?.accountCapabilities?.get(Capability.SYNC)?.let(SyncWindow::from)

    /**
     * The colour the user gave [id] on the web (#132), or null where the server does not say.
     *
     * Off the account's `urn:plmail:params:jmap:account` entry, which is per account where the
     * appearance capability is the user's. Null on a server older than pl_mail v0.5.0, and the app
     * then colours the account as it always has.
     */
    fun accountColor(id: AccountId): AccountColor? =
        account(id)?.accountCapabilities?.get(Capability.ACCOUNT)?.let(AccountColor::from)

    /**
     * Whose mailbox [id] is and what this person may do in it (#225), or null for one of their own.
     *
     * Read off the capability rather than `isPersonal`, which says the same thing less: a server
     * older than pl_mail v0.6.0 shares nothing and sends neither.
     */
    fun sharedMailbox(id: AccountId): SharedMailboxCapability? =
        account(id)
            ?.accountCapabilities
            ?.get(Capability.SHARED_MAILBOX)
            ?.let(SharedMailboxCapability::from)
}

/**
 * An account's colour, as the web paints its dot and the corner mark on its rows (#132).
 *
 * Two shades, because the web's palette has one for each theme; a colour the user picked themselves
 * is one hex and arrives as both. Literal `#rrggbb` rather than a palette index: the palette is the
 * web's, eight entries today, and an index would tie this build to its order.
 */
data class AccountColor(val light: String, val dark: String) {
    companion object {
        private val HEX = Regex("^#[0-9a-fA-F]{6}$")

        /**
         * Null unless [AccountColor.light] is a `#rrggbb`. A missing or malformed dark shade falls
         * back to the light one, which is what a user's own colour is anyway.
         */
        fun from(json: JsonObject): AccountColor? {
            fun hex(key: String) =
                (json[key] as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.content
                    ?.takeIf { HEX.matches(it) }
                    ?.lowercase()

            val light = hex("color") ?: return null

            return AccountColor(light = light, dark = hex("darkColor") ?: light)
        }
    }
}

@Serializable
data class Account(
    val name: String = "",
    val isPersonal: Boolean = true,
    val isReadOnly: Boolean = false,
    val accountCapabilities: Map<String, JsonObject> = emptyMap(),
)

/**
 * The `urn:ietf:params:jmap:core` limits, with the spec's defaults where the server omits one.
 *
 * Read from the session rather than hardcoded so an instance configured for larger uploads is not
 * second-guessed by its own client.
 */
data class CoreCapability(
    val maxSizeUpload: Long = 50_000_000,
    val maxConcurrentUpload: Int = 4,
    val maxSizeRequestObject: Long = 10_000_000,
    val maxConcurrentRequests: Int = 4,
    val maxCallsInRequest: Int = 16,
    val maxObjectsInGet: Int = 500,
    val maxObjectsInSet: Int = 500,
) {
    companion object {
        fun from(json: JsonObject): CoreCapability {
            val defaults = CoreCapability()

            fun long(key: String, fallback: Long) =
                (json[key] as? JsonPrimitive)?.content?.toLongOrNull() ?: fallback

            fun int(key: String, fallback: Int) =
                (json[key] as? JsonPrimitive)?.content?.toIntOrNull() ?: fallback

            return CoreCapability(
                maxSizeUpload = long("maxSizeUpload", defaults.maxSizeUpload),
                maxConcurrentUpload = int("maxConcurrentUpload", defaults.maxConcurrentUpload),
                maxSizeRequestObject = long("maxSizeRequestObject", defaults.maxSizeRequestObject),
                maxConcurrentRequests =
                    int("maxConcurrentRequests", defaults.maxConcurrentRequests),
                maxCallsInRequest = int("maxCallsInRequest", defaults.maxCallsInRequest),
                maxObjectsInGet = int("maxObjectsInGet", defaults.maxObjectsInGet),
                maxObjectsInSet = int("maxObjectsInSet", defaults.maxObjectsInSet),
            )
        }
    }
}

/**
 * The per-account `urn:ietf:params:jmap:submission` limits.
 *
 * [maxDelayedSend] is the **only** thing that decides whether this app offers "send later", and it
 * is read here rather than compared against a constant: the ceiling is the server's to pick —
 * plMail holds a messenger envelope rather than handing HOLDFOR to a relay, so the number is a
 * retention decision that instance made and not a property of the protocol. Zero means the feature
 * is hidden, which is also what the spec's default says for a server that publishes nothing.
 *
 * [extensions] is `submissionExtensions`, the SMTP extensions the server will honour through the
 * envelope, keyed by extension name. `FUTURERELEASE` carrying `HOLDFOR`/`HOLDUNTIL` (RFC 4865) is
 * the one this client uses. Checked as well as [maxDelayedSend] because the two answer different
 * questions — how long a hold may be, and whether a hold can be asked for at all.
 */
data class SubmissionCapability(
    val maxDelayedSend: Long = 0,
    val extensions: Map<String, List<String>> = emptyMap(),
) {
    /** Whether an absolute release time may be asked for. */
    val supportsHoldUntil: Boolean
        get() = HOLD_UNTIL in futureRelease

    /** Whether a relative hold may be asked for. */
    val supportsHoldFor: Boolean
        get() = HOLD_FOR in futureRelease

    /**
     * Whether "send later" exists on this account at all.
     *
     * Both halves, because either one alone is a promise the server has not made: a ceiling with no
     * `FUTURERELEASE` is a server that would refuse the parameter, and the extension with a ceiling
     * of zero is a server that would refuse every value of it.
     */
    val supportsScheduledSend: Boolean
        get() = maxDelayedSend > 0 && (supportsHoldUntil || supportsHoldFor)

    /** The longest hold this account accepts, as a duration rather than a number. */
    val longestHold: Duration
        get() = Duration.ofSeconds(maxDelayedSend)

    private val futureRelease: Set<String>
        get() =
            extensions[FUTURE_RELEASE].orEmpty().mapTo(mutableSetOf()) { it.uppercase(Locale.ROOT) }

    companion object {
        private const val FUTURE_RELEASE = "FUTURERELEASE"
        private const val HOLD_FOR = "HOLDFOR"
        private const val HOLD_UNTIL = "HOLDUNTIL"

        fun from(json: JsonObject): SubmissionCapability {
            val extensions =
                (json["submissionExtensions"] as? JsonObject).orEmpty().mapValues { (_, value) ->
                    (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
                }

            return SubmissionCapability(
                maxDelayedSend =
                    (json["maxDelayedSend"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0,
                extensions = extensions,
            )
        }

        private fun JsonObject?.orEmpty(): Map<String, kotlinx.serialization.json.JsonElement> =
            this ?: emptyMap()

        private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> =
            this ?: emptyList()
    }
}

/**
 * The per-account calendar limits, from the draft's account capability (draft-ietf-jmap-calendars
 * §1.5).
 *
 * The draft gives a client no calendar limit to obey, so the server holds its calendar gets to
 * core's `maxObjectsInGet` and that is what [from] reads. [materialisedHorizon] is a plMail key in
 * the draft's object; a server that publishes none leaves it empty, which the app already treats as
 * "unknown".
 */
data class CalendarsCapability(
    val maxEventsInGet: Int = 100,
    val maxEventsInSet: Int = 500,
    /** False on every account today — the server owns which calendars exist. */
    val mayCreateCalendar: Boolean = false,
    val materialisedHorizon: MaterialisedHorizon = MaterialisedHorizon(),
) {
    companion object {
        fun from(json: JsonObject, core: CoreCapability): CalendarsCapability {
            val defaults = MaterialisedHorizon()
            val horizon = json["materialisedHorizon"] as? JsonObject

            return CalendarsCapability(
                maxEventsInGet = core.maxObjectsInGet,
                maxEventsInSet = core.maxObjectsInSet,
                mayCreateCalendar =
                    (json["mayCreateCalendar"] as? JsonPrimitive)?.booleanOrNull ?: false,
                materialisedHorizon =
                    MaterialisedHorizon(
                        past = (horizon?.get("past") as? JsonPrimitive)?.content ?: defaults.past,
                        future =
                            (horizon?.get("future") as? JsonPrimitive)?.content ?: defaults.future,
                    ),
            )
        }
    }
}

/**
 * How far either side of today the server has actually expanded recurring events.
 *
 * Both values are **opaque**: they are PHP relative-date expressions (`-1 year`, `+2 years`), not
 * ISO 8601 durations, and nothing in the client may parse them. They exist so a query outside the
 * window can be explained to the user — outside it the server answers from a partial index and
 * quietly returns less than it holds, which is indistinguishable from an empty month unless the
 * client says so.
 */
data class MaterialisedHorizon(val past: String = "", val future: String = "")

/**
 * The `urn:plmail:params:jmap:contacts` limits.
 *
 * Advertised so a type-ahead does not have to discover the cap by having a request silently
 * shortened. The server caps rather than refuses — it echoes the limit it used — so a client that
 * ignored these would still work and would quietly ask for a sequential scan per keystroke.
 */
data class ContactsCapability(val defaultSuggestions: Int = 8, val maxSuggestions: Int = 50) {
    companion object {
        fun from(json: JsonObject): ContactsCapability {
            val defaults = ContactsCapability()

            fun int(key: String, fallback: Int) =
                (json[key] as? JsonPrimitive)?.content?.toIntOrNull() ?: fallback

            return ContactsCapability(
                defaultSuggestions = int("defaultSuggestions", defaults.defaultSuggestions),
                maxSuggestions = int("maxSuggestions", defaults.maxSuggestions),
            )
        }
    }
}

/**
 * The appearance capability: a compact read of the current settings, plus the vocabularies.
 *
 * The four values in [hint] are the *whole* point of it being in the session. `Appearance/get` is
 * the authoritative read and needs a round trip; these arrive with discovery, which the app already
 * does before it draws anything, so the first frame can be painted in the theme the user actually
 * chose rather than in the default followed by a flash.
 *
 * [themes] is read rather than assumed because it is how a client discovers a theme it does not
 * have — `paper` is one today — without having to be told.
 *
 * [unreadEmphases] and [fontFamilies] arrived with the server's v0.0.35/v0.0.36 releases and are
 * empty on anything older. Empty is therefore "this server does not offer the setting", not "this
 * server offers none of them": a client that drew a picker from a hardcoded list would show three
 * choices against a server that refuses all three with `invalidProperties`, and the patch is
 * validated whole, so the refusal would take the rest of the write down with it.
 */
data class AppearanceCapability(
    val hint: AppearanceHint = AppearanceHint(),
    val themes: List<String> = emptyList(),
    val layouts: List<String> = emptyList(),
    val densities: List<String> = emptyList(),
    val unreadEmphases: List<String> = emptyList(),
    val fontFamilies: List<String> = emptyList(),
    /**
     * The clamps, keyed by property — `paneAlpha`, `paneBlur`, `radius`, `scrimAlpha`, `mainAlpha`,
     * and since v0.0.36 `previewLines` and `fontScale`.
     *
     * Parsed by name rather than into a field per knob, which is what let the two new ones arrive
     * with no change here at all. `previewLines` publishes whole numbers and is read as a float
     * like the rest; the server clamps it and reports the integer it stored, so nothing downstream
     * has to round.
     */
    val ranges: Map<String, ClosedRange> = emptyMap(),
    /**
     * Whether this person wants the inbox in tabs at all, or null where the server does not say.
     *
     * Not an appearance property — `Appearance/get` does not carry it and `Appearance/set` cannot
     * change it — but published beside the hint for the same reason the hint is here: it is one
     * user-level choice about how the lists are drawn, and `Thread.category` is served either way,
     * so the category alone cannot tell a client that tabs were switched off. A hint like [hint],
     * and as stale as the Session it came in.
     */
    val inboxTabs: Boolean? = null,
) {
    /** The bounds for one numeric knob, or null when this server does not publish it. */
    fun range(property: String): ClosedRange? = ranges[property]

    companion object {
        fun from(json: JsonObject): AppearanceCapability {
            fun strings(key: String) =
                (json[key] as? JsonArray).orEmpty().mapNotNull {
                    (it as? JsonPrimitive)?.content
                }

            val compact = json["appearance"] as? JsonObject

            fun hint(key: String) = (compact?.get(key) as? JsonPrimitive)?.content

            return AppearanceCapability(
                hint =
                    AppearanceHint(
                        theme = hint("theme"),
                        layout = hint("layout"),
                        accent = hint("accent"),
                        density = hint("density"),
                    ),
                themes = strings("themes"),
                layouts = strings("layouts"),
                densities = strings("densities"),
                unreadEmphases = strings("unreadEmphases"),
                fontFamilies = strings("fontFamilies"),
                inboxTabs = (json["inboxTabs"] as? JsonPrimitive)?.booleanOrNull,
                ranges =
                    (json["ranges"] as? JsonObject)
                        .orEmpty()
                        .mapNotNull { (name, bounds) ->
                            val range = bounds as? JsonObject ?: return@mapNotNull null
                            val min = (range["min"] as? JsonPrimitive)?.content?.toFloatOrNull()
                            val max = (range["max"] as? JsonPrimitive)?.content?.toFloatOrNull()

                            if (min == null || max == null) null else name to ClosedRange(min, max)
                        }
                        .toMap(),
            )
        }
    }
}

/**
 * The session's four-field appearance summary.
 *
 * Deliberately loose strings: this is the same vocabulary `Appearance/get` answers in, and the one
 * resolver in `:core:designsystem` is what turns either of them into types. `accent` has no Android
 * counterpart today — each theme here carries its own accent, tuned to pass AA on that theme's
 * surfaces — so it is carried and not used rather than dropped, because a client that never parsed
 * it could not later notice it had arrived.
 */
data class AppearanceHint(
    val theme: String? = null,
    val layout: String? = null,
    val accent: String? = null,
    val density: String? = null,
)

/** A numeric knob's published bounds. */
data class ClosedRange(val min: Float, val max: Float) {
    fun clamp(value: Float): Float = value.coerceIn(min, max)
}

/**
 * How much of one account the server has actually got hold of, per `urn:plmail:params:jmap:sync`.
 *
 * Both fields answer the same user question — "why can I not find a mail I know exists?" — and
 * neither is about this device. The client's own cached count answers a different question and both
 * are worth showing.
 *
 * The server keeps every message an account has; there is no retention setting to report, so an
 * unfinished backfill is the only gap it can honestly name. Older servers still publish a
 * `syncLimit` here from when there was one — [from] does not read it, which is the whole of the
 * compatibility story: an unknown key in a capability object is ignored, never an error.
 *
 * [backfillTarget] is a message *count*, not a date — how far back a completed backfill reached, 0
 * meaning the whole mailbox. Null means none has ever finished, which is why it cannot be collapsed
 * into 0. A positive number is an account the retired cap stopped short, and reads as unfinished.
 *
 * [backfillPending] means "there is mail still coming", not "a worker is running this second".
 * Nothing records the latter, and a client that worded it as progress would be inventing a
 * guarantee.
 *
 * [needsAttention] answers a third question and the sharpest one: **has this account stopped
 * working?** A dead OAuth grant is otherwise invisible over JMAP — the account stays in the
 * session, every method keeps answering, and no mail ever arrives again, so the app shows an inbox
 * that has simply gone quiet with nothing to explain it. [attentionKind] is the server's own token
 * for what kind of stopped, so this app can write its own sentence rather than render somebody
 * else's translated card, and [attentionSeverity] says whether it is worth interrupting for.
 *
 * All three of the attention fields default to "fine". An older plMail publishes none of them, and
 * reading silence as trouble would put a warning on every account of every server that predates the
 * feature.
 */
data class SyncWindow(
    val backfillTarget: Int? = null,
    val backfillPending: Boolean = false,
    val needsAttention: Boolean = false,
    /**
     * `account_reconnect`, `push_degraded`, `push_lapsed`, … or null. Never parsed into an enum.
     */
    val attentionKind: String? = null,
    /** `critical`, `warning` or `notice`, or null. */
    val attentionSeverity: String? = null,
) {
    companion object {
        fun from(json: JsonObject): SyncWindow =
            SyncWindow(
                backfillTarget = (json["backfillTarget"] as? JsonPrimitive)?.content?.toIntOrNull(),
                backfillPending =
                    (json["backfillPending"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
                        ?: false,
                needsAttention =
                    (json["needsAttention"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
                        ?: false,
                // Kept as the wire token rather than resolved to an enum, for
                // the reason `Mailbox.color` is: a kind a newer server invents
                // has to survive to the screen, where it can at least be shown
                // as "this account needs attention", instead of being erased by
                // a `when` written today.
                //
                // `wordOrNull` rather than a plain cast, because JsonNull *is* a
                // JsonPrimitive and its content is the four characters "null" --
                // and the server sends an explicit null here for every working
                // account, which is nearly all of them.
                attentionKind = json["attentionKind"]?.wordOrNull(),
                attentionSeverity = json["attentionSeverity"]?.wordOrNull(),
            )
    }
}

/**
 * The `urn:plmail:params:jmap:push` vendor extension: which transports this instance can deliver
 * over.
 *
 * RFC 8620 defines no standard place for any of this, so a strict parser sees none of it.
 *
 * **The three fields take three different rules for absence, and each one is deliberate.**
 * - [vapidPublicKey] is blank when Web Push is unconfigured. Blank rather than missing, so it is
 *   always safe to read.
 * - [knowsFcm] distinguishes an instance that says `"fcm": false` from one that predates FCM and
 *   says nothing. Both mean "do not offer Firebase" and the *reason* differs: the first is an
 *   administrator who has not pasted a Firebase project in yet, the second is a server that has to
 *   be upgraded first. Telling a self-hoster to upgrade a server that is already current, or to
 *   configure a page that does not exist, are equally useless instructions.
 * - [fcmConfig] is absent — not null — when FCM is off, because a null object invites a caller to
 *   read `.projectId` off it and get null. Check [fcm] first; this is a value that either exists or
 *   does not.
 */
data class PushCapability(
    val vapidPublicKey: String? = null,
    /** Whether Firebase is configured *and* switched on. */
    val fcm: Boolean = false,
    /** Whether the server answered the FCM question at all. False on an instance predating FCM. */
    val knowsFcm: Boolean = false,
    val fcmConfig: FcmConfig? = null,
    /**
     * Whether an FCM subscription may carry `keys`, and the server seals pushes with content in
     * them to those keys. False on a server that predates it — which refuses the property, so this
     * is checked before any are sent.
     */
    val fcmEncryption: Boolean = false,
) {
    /** Whether a Web Push (or UnifiedPush) subscription may be created against this instance. */
    val webPush: Boolean
        get() = vapidPublicKey != null

    companion object {
        fun from(json: JsonObject): PushCapability {
            val fcm = json["fcm"] as? JsonPrimitive

            return PushCapability(
                vapidPublicKey = (json["vapidPublicKey"] as? JsonPrimitive)?.contentOrNullIfBlank(),
                fcm = fcm?.content?.toBooleanStrictOrNull() ?: false,
                knowsFcm = fcm != null,
                fcmConfig = (json["fcmConfig"] as? JsonObject)?.let(FcmConfig::from),
                fcmEncryption =
                    (json["fcmEncryption"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
                        ?: false,
            )
        }
    }
}

/**
 * The public values Android's `FirebaseOptions.Builder` needs, published by the server.
 *
 * The normal Android arrangement — a `google-services.json` processed at build time — cannot work
 * for plMail: one APK serves every installation and every installation has its own Firebase
 * project. So the server publishes these and the client builds `FirebaseOptions` at runtime,
 * against whatever instance this install is signed into.
 *
 * All of them ship inside every Firebase app's APK and are public by nature. The service-account
 * key that can actually *send* never leaves the server.
 */
data class FcmConfig(
    val projectId: String,
    val applicationId: String,
    val apiKey: String,
    val senderId: String,
    /**
     * The Android package the four values above were registered against, or empty from a server
     * that does not publish it.
     *
     * **Not an input to `FirebaseOptions`** — it is the one value here that exists to be compared
     * rather than used. Firebase binds a `mobilesdk_app_id` to one Android package and refuses a
     * registration from any other, so an instance whose project registers a package no plMail build
     * uses is complete, valid and undeliverable: the server reports it live, and the failure
     * happens inside Google with nothing in the four values to hint at it. With this, the client
     * can say which package was registered and which one it is — see `PushUnavailable`'s
     * `PACKAGE_MISMATCH`.
     *
     * Empty is not a mismatch. A server older than this field publishes nothing, and treating its
     * silence as a wrong package would break FCM on every instance that works today.
     */
    val packageName: String = "",
) {
    /**
     * Whether the four values Firebase needs are present. A partial config cannot initialise it.
     *
     * [packageName] is deliberately not part of this: it is a diagnostic, it is absent from older
     * servers, and a config without it is still one Firebase can be built from.
     */
    val isComplete: Boolean
        get() =
            projectId.isNotBlank() &&
                applicationId.isNotBlank() &&
                apiKey.isNotBlank() &&
                senderId.isNotBlank()

    companion object {
        fun from(json: JsonObject): FcmConfig {
            fun value(key: String) = (json[key] as? JsonPrimitive)?.content.orEmpty()

            return FcmConfig(
                projectId = value("projectId"),
                applicationId = value("applicationId"),
                apiKey = value("apiKey"),
                senderId = value("senderId"),
                packageName = value("packageName"),
            )
        }
    }
}

private fun JsonPrimitive.contentOrNullIfBlank(): String? = content.takeIf { it.isNotBlank() }

/**
 * A JSON string's value, or null for anything that is not one.
 *
 * The guard that matters is `JsonNull`: it is a [JsonPrimitive] like any other and its `content` is
 * the literal text `null`, so the obvious `as? JsonPrimitive` leaves a field carrying the *word*
 * null — which every `when` downstream then reads as a value it does not recognise, for the case
 * that is supposed to mean "nothing to report".
 */
private fun kotlinx.serialization.json.JsonElement.flag(): Boolean? =
    (this as? JsonPrimitive)
        ?.takeIf { it !is kotlinx.serialization.json.JsonNull }
        ?.content
        ?.toBooleanStrictOrNull()

private fun kotlinx.serialization.json.JsonElement.wordOrNull(): String? =
    (this as? JsonPrimitive)
        ?.takeIf { it !is kotlinx.serialization.json.JsonNull }
        ?.contentOrNullIfBlank()

/** [serverVersion] is the one the web's footer shows. */
data class UserSettingsCapability(val serverVersion: String?)
