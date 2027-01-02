package de.plmail.jmap.protocol

/**
 * Capability URNs.
 *
 * [PUSH] and the calendars URNs behave **oppositely** in the one place it matters. [PUSH] must
 * never appear in a request's `using` list — the server advertises it in the session but rejects it
 * as a declared capability, failing the whole request with `unknownCapability`. [CALENDARS] is the
 * reverse: a calendar method call that omits it is refused.
 *
 * So the advertised set and the usable set are deliberately different things, and which side a
 * vendor URN falls on cannot be guessed from the URN. [USING_MAIL] and [USING_CALENDARS] are what
 * requests actually declare.
 */
object Capability {
    const val CORE = "urn:ietf:params:jmap:core"
    const val MAIL = "urn:ietf:params:jmap:mail"
    const val SUBMISSION = "urn:ietf:params:jmap:submission"
    const val PUSH = "urn:plmail:params:jmap:push"

    /**
     * Calendars, under the IETF draft's URN (draft-ietf-jmap-calendars) and in the draft's shape:
     * an event's `calendarIds` map, one `recurrenceRule`, `baseEventId` on an occurrence.
     *
     * The only calendars URN plMail serves since pl_mail#879, which retired its own
     * `urn:plmail:params:jmap:calendars`.
     */
    const val CALENDARS = "urn:ietf:params:jmap:calendars"

    /** Tasks, draft-ietf-jmap-tasks-07 (#130), served from the calendars' account. */
    const val TASKS = "urn:ietf:params:jmap:tasks"

    const val CONTACTS = "urn:plmail:params:jmap:contacts"

    /**
     * RFC 9610, JMAP for Contacts: `AddressBook` and `ContactCard`, cards in JSContact (RFC 9553).
     *
     * What the contacts screen reads and writes (#117). [CONTACTS] stays beside it for what the RFC
     * has no method for — autocomplete, duplicates, merge and the mail exchanged with somebody —
     * while its own `Contact/get`, `/query` and `/set`, which overlap these, are on their way out
     * (pl_mail#409) and nothing here calls them.
     */
    const val IETF_CONTACTS = "urn:ietf:params:jmap:contacts"
    const val APPEARANCE = "urn:plmail:params:jmap:appearance"

    /**
     * Backfill progress, and the one URN here that is never declared.
     *
     * It advertises numbers rather than methods — there is nothing to call under it — so it appears
     * in the session's `accountCapabilities` and in no request's `using` list. The name is older
     * than what it now carries: it published a retention window too, until the server stopped
     * having one. See [Session.syncWindow].
     */
    const val SYNC = "urn:plmail:params:jmap:sync"

    /**
     * How an account is presented: its colour (#132). Like [SYNC], numbers rather than methods, in
     * `accountCapabilities` and in no request's `using` list. See [Session.accountColor].
     */
    const val ACCOUNT = "urn:plmail:params:jmap:account"

    /**
     * A mailbox somebody shared with this person, or one nobody owns (pl_mail#1068, #1092): its
     * owner and this person's rights, per account. See [Session.sharedMailbox].
     */
    const val SHARED_MAILBOX = "urn:plmail:params:jmap:shared-mailbox"

    /**
     * The inbox tabs as the reader arranged them on the web: `InboxTab/get` and `/changes`,
     * `Thread.inboxTab`, the `threadInboxTab` filter and `Thread/set { inboxTab }`.
     *
     * Advertised on **every account** rather than only at the top level, though the tabs are the
     * user's: `Thread.inboxTab` is account-scoped and so is the change log a push is sent from. Its
     * absence is the signal that the server predates the extension, and the app then draws the five
     * built-in categories off `Thread.category` exactly as it did before.
     */
    const val INBOX_TABS = "urn:plmail:params:jmap:inboxtabs"

    /**
     * End-to-end encryption (#9): `Keyring/get`, the `ContactKey` and `DecryptedMail` methods, and
     * the constants an app needs to open what the browser wrapped — the KDF's info string and the
     * purpose of every wrapping. Per user at the top level; each account's entry says only whether
     * the account keeps decrypted copies of encrypted mail.
     */
    const val KEYS = "urn:plmail:params:jmap:keys"

    /**
     * Which mail may interrupt, chosen once per user (pl_mail#369): `NotificationSettings/get` and
     * `/set`. Per user at the top level. Its absence is a server older than the extension, and the
     * app then keeps its own switches on the phone, exactly as before.
     */
    const val NOTIFICATIONS = "urn:plmail:params:jmap:notifications"

    /**
     * Pins (#105, pl_mail#654): the keyword `$pinned` and the sort property `pinned`, with the
     * user's choices about them. At the top of the Session only. Absent, pinning is hidden.
     */
    const val PINS = "urn:plmail:params:jmap:pins"

    /**
     * Whether the user reads mail as conversations or as single emails (#106, pl_mail#615): `{
     * conversationView }`. At the top of the Session only. Absent means conversations.
     */
    const val LIST_VIEW = "urn:plmail:params:jmap:listview"

    /**
     * The rows of the merged label list (#293, pl_mail#1347): `LabelGroup/get`, `/changes`, `/set`
     * and `/apply`. Advertised on every account; every account answers with the same rows.
     */
    const val LABEL_GROUPS = "urn:plmail:params:jmap:labelgroups"

    /**
     * plMail's remote images (pl_mail#934, #57): `alwaysShowImages` at the top of the Session, and
     * `TrustedImageSender/get` and `/set`, the web's list of senders whose images load. Per user.
     */
    const val REMOTE_IMAGES = "urn:plmail:params:jmap:remoteimages"

    /**
     * Saving an attachment to one of the user's connections (#24, pl_mail#936): `Integration/get`
     * and `Integration/upload`, at the top of the Session. The server uploads; absent, the reader
     * offers no "Save to".
     */
    const val INTEGRATIONS = "urn:plmail:params:jmap:integrations"

    /**
     * Gmail's emoji reactions (#237, pl_mail#1151): `reaction`, `reactionTo`, `reactions` and
     * `canReact` on `Email/get`, `Email/react` to send one, and `sendReactions` at the top of the
     * Session. The server decides everything: `canReact` already holds the person's setting, the
     * mailbox's send right and Gmail's limits.
     */
    const val REACTIONS = "urn:plmail:params:jmap:reactions"

    /**
     * The reader's unified inboxes (pl_mail#265): `UnifiedInbox/get` and `/changes`. Advertised at
     * the top of the Session, with the `icons` an inbox can wear, and on every account. Its absence
     * is a server older than the extension, and the app then draws one inbox over every account.
     */
    const val UNIFIED_INBOXES = "urn:plmail:params:jmap:unifiedinboxes"

    /**
     * Templates (pl_mail#26): `Template/get|set|render` and `TemplateFolder/get|set`. Per user at
     * the top level, with the variable vocabulary. Its absence is a server older than the
     * extension, and the app then offers no templates at all.
     */
    const val TEMPLATES = "urn:plmail:params:jmap:templates"

    /**
     * The web's AI features (#184, pl_mail#946): `AiJob/set` and `/get`, one object for every
     * feature, and `features` at the top of the Session saying which this person may use. Absent,
     * the app offers no AI at all.
     */
    const val AI = "urn:plmail:params:jmap:ai"

    /**
     * What an administrator allows this person (pl_mail#1069), at the top of the Session: feature
     * switches and the rules for mailboxes, `mailboxes.shareOwn` among them (#226, pl_mail#1094).
     * See [Session.mayShareOwn].
     */
    const val POLICIES = "urn:plmail:params:jmap:policies"

    /**
     * Deleting mail for good (#257, pl_mail#1401): `Email/purge`, and `{ deleteNow }` at the top of
     * the Session, the person's Delete-now switch. Absent, or with the switch off, the app offers
     * no Delete forever.
     */
    const val DISPOSAL = "urn:plmail:params:jmap:disposal"

    /**
     * The web's document viewer for an app (#285, #286, pl_mail#1404): `AttachmentPreview/get`,
     * which answers a document with a page to show in a WebView, an archive with its listing and
     * anything else with a reason. `{ grantLifetime }` at the top of the Session. Absent, every
     * attachment is handed to another app as before.
     */
    const val ATTACHMENT_PREVIEW = "urn:plmail:params:jmap:attachmentpreview"

    /** What a person sets under Settings on the web, one object per person (pl_mail#1030). */
    const val PREFERENCES = "urn:plmail:params:jmap:preferences"

    /** Every setting of the web, described for an app to draw (#234, pl_mail#1030). */
    const val USER_SETTINGS = "urn:ietf:params:jmap:usersettings"

    /** The usual declaration for a mail request. */
    val USING_MAIL = listOf(CORE, MAIL)

    /**
     * For calendar requests. Mail is deliberately absent: a calendar request needs nothing from it,
     * and declaring capabilities a request does not use is how a client ends up broken on an
     * instance where one of them is switched off.
     */
    val USING_CALENDARS = listOf(CORE, CALENDARS)

    /** For task requests: the tasks URN alone, as for calendars. */
    val USING_TASKS = listOf(CORE, TASKS)

    /** For requests that also submit mail. */
    val USING_MAIL_SUBMISSION = listOf(CORE, MAIL, SUBMISSION)

    /**
     * For `Contact/autocomplete`.
     *
     * Mail is absent for the same reason it is absent from a calendar request: the method reads the
     * harvested address book and nothing from the mail capability. The server happens to answer
     * without this declared — verified against the 8002 stack — which is exactly the kind of
     * leniency that stops being true on the instance where the extension is switched off.
     */
    val USING_CONTACTS = listOf(CORE, CONTACTS)

    /**
     * For the `InboxTab` methods and a `Thread/set` that files a conversation in a tab.
     *
     * Only ever sent to an account that advertises [INBOX_TABS]: a server older than the extension
     * would refuse the whole request with `unknownCapability`, so a request that might reach one
     * declares [USING_MAIL] and does not call these methods at all.
     */
    val USING_INBOX_TABS = listOf(CORE, MAIL, INBOX_TABS)

    /** For `Keyring/get`. Per user like appearance, so no mail capability is involved. */
    val USING_KEYS = listOf(CORE, KEYS)

    /** For `Appearance/get` and `Appearance/set`. Per user, so no mail capability is involved. */
    val USING_APPEARANCE = listOf(CORE, APPEARANCE)

    /** For `NotificationSettings/get` and `/set`. Per user, like appearance. */
    val USING_NOTIFICATIONS = listOf(CORE, NOTIFICATIONS)

    /** For `TrustedImageSender/get` and `/set`. Per user too. */
    val USING_REMOTE_IMAGES = listOf(CORE, REMOTE_IMAGES)

    /** For `Integration/get` and `/upload`. */
    val USING_INTEGRATIONS = listOf(CORE, INTEGRATIONS)

    /** For `Email/react` (#237). */
    val USING_REACTIONS = listOf(CORE, MAIL, REACTIONS)

    /**
     * For the contacts screen: the RFC's cards and books, and plMail's own duplicates, merge and
     * reference-mail methods, which a request may mix.
     */
    val USING_CONTACT_CARDS = listOf(CORE, IETF_CONTACTS, CONTACTS)

    /** For the template methods. Per user, so no mail capability is involved. */
    val USING_TEMPLATES = listOf(CORE, TEMPLATES)

    /** For `AiJob/set` and `/get`. Per user, so no mail capability is involved. */
    val USING_AI = listOf(CORE, AI)

    val USING_PREFERENCES = listOf(CORE, PREFERENCES)

    /** For `Email/purge`. */
    val USING_DISPOSAL = listOf(CORE, MAIL, DISPOSAL)

    /** For `AttachmentPreview/get`. */
    val USING_ATTACHMENT_PREVIEW = listOf(CORE, MAIL, ATTACHMENT_PREVIEW)

    val USING_USER_SETTINGS = listOf(CORE, USER_SETTINGS)

    val USING_SHARED_MAILBOXES = listOf(CORE, SHARED_MAILBOX)

    /** For the `LabelGroup` methods, which apply to mail as well. */
    val USING_LABEL_GROUPS = listOf(CORE, MAIL, LABEL_GROUPS)

    /** For `UnifiedInbox/get`. Only ever sent to an account that advertises [UNIFIED_INBOXES]. */
    val USING_UNIFIED_INBOXES = listOf(CORE, MAIL, UNIFIED_INBOXES)
}
