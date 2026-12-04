package de.plmail.feature.mail.reader

import de.plmail.core.data.AiRefused
import de.plmail.core.data.AiService
import de.plmail.jmap.methods.AiJob
import de.plmail.jmap.protocol.AiCapability
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Where one request to the model stands (#184), as the reader draws it: the job's status, the text
 * so far, and once done the server's answer.
 */
data class AiAnswer(
    val status: String = AiJob.WAITING,
    val text: String = "",
    /** The answer's plain values once done, by name; see [AiJob.resultFields]. */
    val result: Map<String, String> = emptyMap(),
    /** A kind from the server (`timeout`, `unreachable`, …) or a refusal's reason (`tooShort`). */
    val error: String? = null,
    val jobId: String? = null,
) {
    val isRunning: Boolean
        get() = status == AiJob.WAITING || status == AiJob.GENERATING

    val isWaiting: Boolean
        get() = status == AiJob.WAITING && text.isEmpty()

    val isDone: Boolean
        get() = status == AiJob.DONE

    val isFailed: Boolean
        get() = status == AiJob.FAILED

    private fun flag(name: String): Boolean = result[name] == "true"

    private fun string(name: String): String? = result[name]

    /** The finished text, or what has arrived so far. */
    val shownText: String
        get() = string("text") ?: text

    /** The conversation or message changed since this was written. */
    val isStale: Boolean
        get() = result["fresh"] == "false"

    val isPartial: Boolean
        get() = flag("partial")

    /** A summary written from the whole of a long conversation. */
    val isFull: Boolean
        get() = flag("full")

    val isAlreadyInTarget: Boolean
        get() = flag("alreadyInTarget")

    val leavesOutQuote: Boolean
        get() = flag("leavesOutQuote")

    /** The source language's name, in the app's language. */
    val fromLabel: String?
        get() = string("fromLabel")

    companion object {
        fun of(job: AiJob): AiAnswer =
            AiAnswer(job.status, job.text, job.resultFields, job.error, job.id)

        fun failed(error: String): AiAnswer = AiAnswer(status = AiJob.FAILED, error = error)
    }
}

/**
 * The reader's AI (#184): what is on, the conversation's summary, and each message's translation.
 */
data class ReaderAiState(
    val capability: AiCapability? = null,
    val summary: AiAnswer? = null,
    /** Whether the summary asked for is of the whole conversation, which reads for minutes. */
    val summaryFull: Boolean = false,
    /** By email uid. */
    val translations: Map<String, AiAnswer> = emptyMap(),
    /** Email uids whose translation is on screen in place of the mail. */
    val showingTranslation: Set<String> = emptySet(),
) {
    val canSummarise: Boolean
        get() = capability?.summary != null

    val canTranslate: Boolean
        get() = capability?.translation != null

    /** The person's chosen language on the web, or null for the app's own. */
    val translationLanguage: String?
        get() = capability?.translation?.language
}

/**
 * Summaries and translations for the conversation in the reader (#184), on the server's AI.
 *
 * Its own class and its own flow, beside the reader's state rather than inside it: the reader
 * rebuilds its state from the cache whenever bodies arrive, and an answer the model spent a minute
 * on must not be one of the things a rebuild forgets.
 *
 * A job the reader stops following — the conversation closed, another one opened — is left to
 * finish on the server, which keeps the summary or translation for next time. Only Stop drops it.
 */
class ReaderAi(private val service: AiService, private val scope: CoroutineScope) {

    private val _state = MutableStateFlow(ReaderAiState())
    val state: StateFlow<ReaderAiState> = _state.asStateFlow()

    private var opened: Pair<String, String>? = null
    private val running = mutableListOf<Job>()

    /**
     * A new conversation: forget the last one's answers, read what is on, and show a stored summary
     * if there is one — reopening a summarised conversation costs no model call. [messageCount]
     * decides whether a summary is worth offering at all.
     */
    fun open(accountKey: String, threadId: String, messageCount: Int) {
        if (opened == accountKey to threadId) return

        opened = accountKey to threadId
        running.forEach { it.cancel() }
        running.clear()
        _state.value = ReaderAiState(capability = _state.value.capability)

        follow {
            val capability = service.capability()
            _state.update { it.copy(capability = capability) }

            val summary = capability?.summary ?: return@follow
            if (messageCount < summary.minMessages) return@follow

            runCatching {
                service.summarise(accountKey, threadId, onlyStored = true).collect { job ->
                    if (job.status == AiJob.DONE) {
                        _state.update { it.copy(summary = AiAnswer.of(job)) }
                    }
                }
            }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    /** Summarise the conversation; [full] reads all of a long one, on the server's worker. */
    fun summarise(full: Boolean = false) {
        val (accountKey, threadId) = opened ?: return

        _state.update { it.copy(summary = AiAnswer(), summaryFull = full) }

        follow {
            run({ answer -> _state.update { it.copy(summary = answer) } }) {
                service.summarise(accountKey, threadId, full = full)
            }
        }
    }

    /** Stop the summary being written: the server drops the call and keeps nothing. */
    fun stopSummary() {
        val (accountKey, _) = opened ?: return
        val jobId = _state.value.summary?.jobId

        running.forEach { it.cancel() }
        running.clear()
        _state.update { it.copy(summary = null) }

        if (jobId != null) scope.launch { service.stop(accountKey, jobId) }
    }

    /**
     * Shows [uid]'s translation in place of the mail, asking for one the first time. [language] is
     * the app's own, used when the person has not chosen one on the web.
     */
    fun translate(uid: String, emailId: String, language: String) {
        val (accountKey, _) = opened ?: return

        _state.update { it.copy(showingTranslation = it.showingTranslation + uid) }

        val existing = _state.value.translations[uid]
        if (existing != null && !existing.isFailed) return

        _state.update { it.copy(translations = it.translations + (uid to AiAnswer())) }

        follow {
            run({ answer ->
                _state.update { it.copy(translations = it.translations + (uid to answer)) }
            }) {
                service.translate(accountKey, emailId, language)
            }
        }
    }

    /** Back to the mail as it was sent; the translation stays, one tap away. */
    fun showOriginal(uid: String) {
        _state.update { it.copy(showingTranslation = it.showingTranslation - uid) }
    }

    private suspend fun run(
        publish: (AiAnswer) -> Unit,
        start: () -> kotlinx.coroutines.flow.Flow<AiJob>,
    ) {
        try {
            start().collect { job -> publish(AiAnswer.of(job)) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (refused: AiRefused) {
            publish(AiAnswer.failed(refused.reason ?: refused.type))
        } catch (_: Throwable) {
            publish(AiAnswer.failed("unreachable"))
        }
    }

    private fun follow(block: suspend () -> Unit) {
        val job = scope.launch { block() }
        running += job
        job.invokeOnCompletion { running.remove(job) }
    }
}
