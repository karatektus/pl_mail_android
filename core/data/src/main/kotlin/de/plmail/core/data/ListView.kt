package de.plmail.core.data

import de.plmail.core.database.AccountEntity
import de.plmail.core.database.MailboxEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey

/**
 * The key of one email's row in a list (#106), where the user reads mail as single emails.
 *
 * The conversation's own key with the email after it, so a conversation's two emails in one list
 * are two rows, and so [FeedMediator], [FeedProjection] and the local half of an action write the
 * same row rather than two copies of it.
 */
internal fun emailEntryUid(
    feedId: String,
    accountKey: String,
    threadId: String,
    emailId: String,
): String = "$feedId#${StoreKey.objectKey(accountKey, threadId)}~$emailId"

/**
 * Whether [accountKey]'s lists show one row per conversation (#106), as the Session last said. True
 * for an account not stored yet, which is what every server without the extension means.
 */
internal suspend fun PlMailDatabase.conversationView(accountKey: String): Boolean =
    accounts().byUid(accountKey)?.conversationView ?: true

/**
 * Whether unread counts are counted in emails (#106): where the user reads single emails, as the
 * web counts them then. A user-level answer, so any account that has it says it for all.
 */
internal fun List<AccountEntity>.inEmails(): Boolean = any { !it.conversationView }

/** A mailbox's unread count as the lists show it: emails or conversations. */
internal fun MailboxEntity.unreadShown(inEmails: Boolean): Int =
    if (inEmails) unreadEmails else unreadThreads
