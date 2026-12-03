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
     * One account's own settings — services, folders, Gmailify, instant delivery. [accountId] is
     * the JMAP account id, which is the web's account id too.
     */
    fun account(accountId: String): String = "/account/$accountId/edit"
}
