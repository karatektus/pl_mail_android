package de.plmail.feature.search

import de.plmail.jmap.mail.MailboxRole
import de.plmail.jmap.search.SearchQuery
import java.time.LocalDate

/**
 * The search screen's quick filters (#205), in the order the chip row shows them.
 *
 * Each one is a way to *write* an operator, not a second kind of search: tapping one appends its
 * operator to the query string, and the string stays the only thing that is searched. That is what
 * lets the same chip read back an operator someone typed by hand — [isActive] looks at the parsed
 * query, not at which chips were tapped — and what keeps the phone, the web and a typed query
 * agreeing about what a search means.
 */
enum class QuickFilter {
    UNREAD,
    ATTACHMENT,
    STARRED,
    FROM,
    DATE,
    FOLDER;

    /** Whether [query] already asks for what this chip writes. */
    fun isActive(query: SearchQuery): Boolean =
        when (this) {
            UNREAD -> query.isUnread
            ATTACHMENT -> query.hasAttachment
            STARRED -> query.isStarred
            FROM -> !query.from.isNullOrBlank()
            DATE -> query.hasDateBound
            FOLDER -> query.mailbox != null
        }

    /**
     * Whether tapping the inactive chip opens a choice rather than writing straight away.
     *
     * A date range and a folder each need a value the chip cannot guess, so they open a menu.
     * [FROM] needs one too, but the person is typed: the chip writes `from:` and leaves the cursor
     * after it, where the suggestions take over.
     */
    val asks: Boolean
        get() = this == DATE || this == FOLDER
}

/** The date ranges the [QuickFilter.DATE] chip offers, as `after:` bounds. */
enum class DateRange(private val daysBack: Long?) {
    TODAY(0),
    WEEK(7),
    MONTH(30),
    YEAR(null);

    /** The first day the range includes, counted back from [today]. */
    fun since(today: LocalDate): LocalDate =
        daysBack?.let { today.minusDays(it) } ?: today.withDayOfYear(1)
}

/** The folders the [QuickFilter.FOLDER] chip offers, each by the word `in:` reads. */
val FOLDER_CHOICES: List<MailboxRole> =
    listOf(
        MailboxRole.INBOX,
        MailboxRole.SENT,
        MailboxRole.DRAFTS,
        MailboxRole.ARCHIVE,
        MailboxRole.JUNK,
        MailboxRole.TRASH,
    )

/**
 * Edits to the query string that the chips and the suggestions make.
 *
 * Pure string work, so it is tested on its own. Every function returns the whole new query; the
 * view model puts it in the field and the cursor at its end.
 */
object QueryEdits {

    /**
     * What tapping [filter] does to [raw] when the chip needs no choice: on writes its operator,
     * off takes out every token that made it on.
     *
     * [FROM][QuickFilter.FROM] turned on writes a bare `from:` with no space after it, so the
     * person's name is typed straight into it.
     */
    fun toggle(raw: String, filter: QuickFilter, parsed: SearchQuery): String =
        if (filter.isActive(parsed)) remove(raw, filter)
        else
            when (filter) {
                QuickFilter.UNREAD -> append(raw, "is:unread ")
                QuickFilter.ATTACHMENT -> append(raw, "has:attachment ")
                QuickFilter.STARRED -> append(raw, "is:starred ")
                QuickFilter.FROM -> append(raw, "from:")
                // These two ask first; see chooseDate and chooseFolder.
                QuickFilter.DATE,
                QuickFilter.FOLDER -> raw
            }

    /** Every token that turns [filter] on, taken out. */
    fun remove(raw: String, filter: QuickFilter): String =
        SearchQuery.removeTokens(raw) { operator, value ->
            when (filter) {
                QuickFilter.UNREAD -> operator == "is" && value.equals("unread", true)
                QuickFilter.ATTACHMENT -> operator == "has"
                QuickFilter.STARRED -> operator == "is" && value.equals("starred", true)
                QuickFilter.FROM -> operator == "from"
                QuickFilter.DATE -> operator == "after" || operator == "before"
                QuickFilter.FOLDER -> operator == "in"
            }
        }

    /**
     * Takes out the tokens a read-back chip stands for, the ones no quick filter covers: every
     * `to:` or `subject:` for those, and only `is:read` for "Read" — `is:unread` and `is:starred`
     * share the operator and are not what that chip shows.
     */
    fun removeOperator(raw: String, operator: String): String =
        SearchQuery.removeTokens(raw) { op, value ->
            if (operator == "is") op == "is" && value.equals("read", ignoreCase = true)
            else op == operator
        }

    /** Replaces any date bound with `after:` the first day of [range]. */
    fun chooseDate(raw: String, range: DateRange, today: LocalDate): String =
        append(remove(raw, QuickFilter.DATE), "after:${range.since(today)} ")

    /** Replaces any `in:` with [role]. */
    fun chooseFolder(raw: String, role: MailboxRole): String =
        append(remove(raw, QuickFilter.FOLDER), "in:${role.wire} ")

    /**
     * What the suggestions should look up: the word being typed, without an operator in front.
     *
     * Empty once the last character is a space, because the word is finished and the next one has
     * not started — suggesting people for it would be suggesting for a word already written.
     */
    fun wordBeingTyped(raw: String): String {
        if (raw.isEmpty() || raw.last() == ' ') return ""

        val word = raw.substringAfterLast(' ')

        return when {
            word.startsWith("from:", ignoreCase = true) -> word.substring(5)
            word.startsWith("to:", ignoreCase = true) -> word.substring(3)
            word.contains(':') -> ""
            else -> word
        }.trim('"')
    }

    /**
     * [raw] with the word being typed replaced by a search for mail from [email].
     *
     * A word that was already `to:` stays `to:` — someone typing a recipient asked for a recipient
     * — and anything else becomes `from:`, the question people usually ask by typing a name.
     */
    fun choosePerson(raw: String, email: String): String {
        val head = if (raw.endsWith(' ')) raw else raw.substringBeforeLast(' ', "")
        val word = if (raw.endsWith(' ')) "" else raw.substringAfterLast(' ')
        val operator = if (word.startsWith("to:", ignoreCase = true)) "to" else "from"

        return append(head, "$operator:$email ")
    }

    private fun append(raw: String, token: String): String {
        val head = raw.trimEnd()
        return if (head.isEmpty()) token else "$head $token"
    }
}
