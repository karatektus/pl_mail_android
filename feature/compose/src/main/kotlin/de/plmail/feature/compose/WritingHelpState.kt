package de.plmail.feature.compose

import de.plmail.jmap.methods.AiJob

/**
 * "Help me write" while its sheet is open (#184): which task was asked for, the instructions for
 * this attempt, and where the model's answer stands.
 *
 * Nothing here is in the message until the writer says so. The web is explicit about the same thing
 * — "Suggested text, not yet in your message" — because a model's paragraph that slid into a draft
 * unnoticed is one that gets sent unread.
 */
data class WritingHelp(
    /**
     * The task last asked for (`reply`, `shorten`, `formal`, `proofread`), null before the first.
     */
    val task: String? = null,
    /** This attempt's instructions, prefilled with the writer's saved note from the web. */
    val note: String = "",
    /** Whether [note] was changed here; an unchanged one is not sent, so the saved one applies. */
    val isNoteEdited: Boolean = false,
    val status: String? = null,
    val text: String = "",
    val error: String? = null,
    val jobId: String? = null,
) {
    val isRunning: Boolean
        get() = status == AiJob.WAITING || status == AiJob.GENERATING

    val isWaiting: Boolean
        get() = status == AiJob.WAITING && text.isEmpty()

    val isDone: Boolean
        get() = status == AiJob.DONE && text.isNotBlank()

    val isFailed: Boolean
        get() = status == AiJob.FAILED

    /** A reply goes in beside what is written; every other task rewrites it, so it replaces it. */
    val replacesDraft: Boolean
        get() = task != null && task != TASK_REPLY

    companion object {
        const val TASK_REPLY = "reply"
    }
}
