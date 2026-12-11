package de.plmail.core.data

import de.plmail.jmap.protocol.SharedMailboxCapability

/**
 * Pages of the web app the app links to rather than rebuilds (#121).
 *
 * Filters, an account's own settings and the health page have no JMAP methods: the web is where
 * they live, so the app sends the user there instead of showing a copy it cannot save. Paths only,
 * joined onto [AccountsRepository.webAppBase], so a server behind a path prefix still gets its own.
 *
 * The slugs are the web's `/settings/{page}` table (pl_mail's `SettingsNavigation`), which keeps a
 * page's address stable when it moves between areas.
 */
object WebPages {
    /** Mail filters: the rules that file, label and forward mail as it arrives. */
    const val FILTERS = "/settings/filters"

    /** Account health: every problem the server sees, each with its repair button. */
    const val HEALTH = "/settings/health"

    /**
     * Every account's settings — services, folders, Gmailify, instant delivery — each in its row's
     * menu, and the mailboxes shared with this person below them (#227).
     *
     * The list rather than one account's page because there is no such page: `/account/{id}/edit`
     * is the password form the menu opens as a modal, so in a browser it is a bare fragment, and
     * the server refuses it outright for an OAuth account and for a mailbox the person does not
     * own.
     */
    const val ACCOUNTS = "/settings/accounts"

    /**
     * The accounts list with [accountId]'s share dialog open (#231, pl_mail#1105). The JMAP account
     * id is the server's. A server older than v0.6.0 ignores `share` and shows the list, where the
     * account's menu has Share, so this is safe to send to any of them.
     */
    fun share(accountId: String): String = "$ACCOUNTS?share=$accountId"

    /** A refused organisation sign-in (pl_mail#1083): an administrator fixes the sign-in itself. */
    private const val ORGANISATION_SIGN_IN_REFUSED = "account_organisation_sign_in_refused"

    /**
     * Where this person repairs an account the server says has stopped working, or null when it is
     * not theirs to repair (#225).
     *
     * - Their own account: the health page, which has a card and a button for it.
     * - An organisation mailbox they manage (pl_mail#1093): the accounts list, whose *Shared with
     *   you* section has *Sign in again* for them. Their health page says nothing about it.
     * - Anything else shared with them: nobody's page they can open. A personal mailbox is repaired
     *   by its owner, an organisation mailbox by an administrator or whoever manages it, and an
     *   organisation sign-in only by an administrator. The banner says who instead of linking.
     *
     * Administrators are not told apart: the Session does not say who is one (pl_mail#1106).
     */
    fun repair(shared: SharedMailboxCapability?, kind: String?): String? =
        when {
            shared == null -> HEALTH
            shared.isOrganisation && shared.manage && kind != ORGANISATION_SIGN_IN_REFUSED ->
                ACCOUNTS
            else -> null
        }
}
