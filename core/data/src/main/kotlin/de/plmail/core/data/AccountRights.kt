package de.plmail.core.data

import de.plmail.core.database.AccountEntity
import de.plmail.jmap.protocol.Session
import de.plmail.jmap.protocol.SharedMailboxCapability

/** The account with what the Session lets this person do in it (#193). */
internal fun AccountEntity.withRights(
    shared: SharedMailboxCapability?,
    session: Session,
): AccountEntity =
    if (shared == null) {
        copy(mayCreateLabels = session.allows("labels"), maySign = session.allows("signature"))
    } else {
        copy(
            isShared = true,
            mayFlag = shared.mayFlag,
            mayOrganize = shared.mayOrganize,
            mayDraft = shared.mayDraft,
            maySend = shared.maySend,
            sendMode = shared.send,
            mayCreateLabels = shared.mayOrganize,
            maySign = shared.manage,
            hasTeam = true,
            peopleJson = shared.people.encodePeople(),
        )
    }

/** Whether this person may do [action] to mail in this account: the server's own rule (#193). */
fun AccountEntity.allows(action: MailAction): Boolean =
    when (action) {
        is MailAction.MarkRead,
        is MailAction.Star,
        is MailAction.Pin -> mayFlag
        MailAction.Archive,
        MailAction.Trash,
        MailAction.MarkSpam,
        MailAction.MoveToInbox,
        is MailAction.SetLabel,
        is MailAction.MoveTo,
        is MailAction.MoveToTab,
        is MailAction.Snooze -> mayOrganize
    }

/** [this] without the swipes this account does not allow. */
fun SwipeActions.within(account: AccountEntity?): SwipeActions {
    fun SwipeAction.orNone(): SwipeAction {
        val isAllowed =
            when (this) {
                SwipeAction.NONE -> true
                SwipeAction.READ -> account?.mayFlag != false
                SwipeAction.ARCHIVE,
                SwipeAction.TRASH,
                SwipeAction.SNOOZE,
                SwipeAction.MOVE -> account?.mayOrganize != false
            }

        return if (isAllowed) this else SwipeAction.NONE
    }

    return copy(toEnd = toEnd.orNone(), toStart = toStart.orNone())
}
