package de.plmail.feature.mail.reader

/**
 * Which messages of a conversation the reader shows, and which it folds into one card (#138).
 *
 * The web app (pl_mail#896, `ConversationFold`) and the iOS app follow the same rules; change them
 * together.
 * - Conversations shorter than [FOLD_MIN_MESSAGES] never fold.
 * - Always shown: the first message, the last two, and every message [alwaysShown] keeps — in the
 *   reader, the ones that were unread when the conversation opened, and drafts.
 * - The rest are hidden, and each run of [FOLD_MIN_RUN] or more in a row becomes one fold. A lone
 *   hidden message stays a row: a fold of one is as tall as the row it replaces.
 */
internal sealed interface FoldSegment<out T> {
    data class Shown<T>(val item: T) : FoldSegment<T>

    data class Folded<T>(val items: List<T>) : FoldSegment<T>
}

internal const val FOLD_MIN_MESSAGES = 5
internal const val FOLD_MIN_RUN = 2

internal fun <T> foldRuns(items: List<T>, alwaysShown: (T) -> Boolean): List<FoldSegment<T>> {
    if (items.size < FOLD_MIN_MESSAGES) return items.map { FoldSegment.Shown(it) }

    val segments = mutableListOf<FoldSegment<T>>()
    val run = mutableListOf<T>()

    fun flush() {
        if (run.size >= FOLD_MIN_RUN) segments += FoldSegment.Folded(run.toList())
        else run.forEach { segments += FoldSegment.Shown(it) }
        run.clear()
    }

    items.forEachIndexed { index, item ->
        if (index == 0 || index >= items.size - 2 || alwaysShown(item)) {
            flush()
            segments += FoldSegment.Shown(item)
        } else {
            run += item
        }
    }
    flush()

    return segments
}

/**
 * The conversation as the reader lists it: its messages, with the middle folded except where the
 * user has opened a fold.
 *
 * A fold is known by its first message's uid ([foldKey]), which is what [openFolds] holds. Kept by
 * what the message was when the conversation opened rather than by whether it is unread now:
 * reading a message marks it read, and folding it away under the reader's thumb as a result would
 * take away what they were reading.
 */
internal fun List<ReaderMessage>.folded(openFolds: Set<String>): List<FoldSegment<ReaderMessage>> =
    foldRuns(this) { it.keptInView || it.email.isDraft }
        .flatMap { segment ->
            if (segment is FoldSegment.Folded && segment.foldKey in openFolds) {
                segment.items.map { FoldSegment.Shown(it) }
            } else {
                listOf(segment)
            }
        }

/**
 * [this] conversation, already folded, in the order the reader draws it (#192).
 *
 * Only the drawing turns round, as on the web (pl_mail#976). The newest message, the expanded ones,
 * the reply target and the fold are all decided on the list in conversation order, and this
 * reverses what came out. Reversing the messages first would expand the oldest one and fold a
 * different middle. A fold keeps its items oldest first, because its key is its first message.
 * [FoldSegment.Folded.drawn] is what the fold lists.
 */
internal fun <T> List<FoldSegment<T>>.drawn(newestFirst: Boolean): List<FoldSegment<T>> =
    if (newestFirst) asReversed() else this

/** A fold's messages as it lists them: newest first where the conversation is (#192). */
internal fun <T> FoldSegment.Folded<T>.drawn(newestFirst: Boolean): List<T> =
    if (newestFirst) items.asReversed() else items

internal val FoldSegment.Folded<ReaderMessage>.foldKey: String
    get() = FOLD_KEY_PREFIX + items.first().email.uid

/** A fold's key in the reader's list, which no message uid can collide with. */
private const val FOLD_KEY_PREFIX = "reader:fold:"

/** One sender in a fold, and how many of its messages they wrote. */
internal data class FoldSender(val name: String, val address: String, val count: Int)

/** The senders of a fold in the order they first wrote, each with their count. */
internal fun List<ReaderMessage>.foldSenders(): List<FoldSender> = groupBy {
    it.email.fromAddress?.lowercase() ?: it.email.fromName.orEmpty()
}
    .map { (address, messages) ->
        val name =
            messages.first().email.fromName?.trim()?.takeIf { it.isNotEmpty() }
                ?: address.substringBefore('@')
        FoldSender(name = name, address = address, count = messages.size)
    }
