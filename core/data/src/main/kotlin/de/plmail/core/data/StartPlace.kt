package de.plmail.core.data

/**
 * Where the app opens (#282, pl_mail#1403), in the server's words, shared with the web: `inbox`,
 * `all`, `starred`, `inbox:<id>` for a unified inbox and `label:<path>` for a label row.
 *
 * The web's rule holds here too: a place that is not in the drawer any more — an inbox deleted, a
 * label renamed, All Mail switched off — opens the Inbox, and the stored choice is left alone,
 * because it may come back.
 */
object StartPlace {
    const val INBOX = "inbox"
    const val ALL_MAIL = "all"
    const val STARRED = "starred"
    const val UNIFIED_INBOX_PREFIX = "inbox:"
    const val LABEL_PREFIX = "label:"

    /**
     * The list [value] names among the drawer's [labels] and unified [inboxes], or null for the
     * Inbox — what nothing chosen means, and where a place that has gone opens.
     */
    fun view(value: String?, labels: List<Label>, inboxes: List<String>): MailView? {
        val shared = labels.filter { it.account == null }

        return when {
            value == null || value == INBOX -> null
            value == ALL_MAIL ->
                shared.firstOrNull { it.role == ALL_MAIL_ROLE }?.let(MailView::Labelled)
            value == STARRED ->
                shared.firstOrNull { it.role == FLAGGED_ROLE }?.let(MailView::Labelled)
            value.startsWith(UNIFIED_INBOX_PREFIX) ->
                value
                    .removePrefix(UNIFIED_INBOX_PREFIX)
                    .takeIf { it in inboxes }
                    ?.let { MailView.Category(MailCategory.PRIMARY, it) }
            value.startsWith(LABEL_PREFIX) ->
                value.removePrefix(LABEL_PREFIX).let { path ->
                    shared
                        .firstOrNull { it.role == null && it.path == path }
                        ?.let(MailView::Labelled)
                }
            else -> null
        }
    }

    /** What to store for a unified inbox: the first one is plain [INBOX], as on the web. */
    fun ofInbox(id: String, inboxes: List<String>): String =
        if (inboxes.firstOrNull() == id) INBOX else UNIFIED_INBOX_PREFIX + id

    fun ofLabel(path: String): String = LABEL_PREFIX + path

    /** The Starred row's role: a flag, not a mailbox. */
    private const val FLAGGED_ROLE = "flagged"
}
