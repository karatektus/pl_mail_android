package de.plmail.core.data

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
}
