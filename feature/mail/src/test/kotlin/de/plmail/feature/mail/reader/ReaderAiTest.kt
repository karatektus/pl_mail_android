package de.plmail.feature.mail.reader

import de.plmail.core.data.AiRefused
import de.plmail.core.data.AiService
import de.plmail.jmap.methods.AiJob
import de.plmail.jmap.protocol.AiCapability
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** #184: what the reader offers, and what it keeps, against a server that answers at once. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderAiTest {

    private class FakeAi(
        var capability: AiCapability? =
            capabilityOf("""{"summary":{"minMessages":2},"translation":{}}"""),
        var stored: AiJob? = null,
        var summary: () -> Flow<AiJob> = { flowOf(done("Anna wants the invoice.")) },
        var translation: () -> Flow<AiJob> = { flowOf(done("Hallo")) },
    ) : AiService {
        val stopped = mutableListOf<String>()
        var summaries = 0
        var translations = 0

        override suspend fun capability() = capability

        override fun translate(accountKey: String, emailId: String, language: String): Flow<AiJob> {
            translations++
            return translation()
        }

        override fun summarise(
            accountKey: String,
            threadId: String,
            full: Boolean,
            onlyStored: Boolean,
        ): Flow<AiJob> =
            if (onlyStored) flowOf(stored ?: AiJob(status = AiJob.FAILED, error = "notStored"))
            else {
                summaries++
                summary()
            }

        override fun write(
            accountKey: String,
            task: String,
            draftHtml: String,
            subject: String,
            inReplyToEmailId: String?,
            note: String?,
        ): Flow<AiJob> = error("not in the reader")

        override suspend fun stop(accountKey: String, jobId: String) {
            stopped += jobId
        }
    }

    // runCurrent, not advanceUntilIdle: the latter leaves backgroundScope's work alone.
    private fun TestScope.reader(fake: FakeAi, messages: Int = 3): ReaderAi =
        ReaderAi(fake, backgroundScope).also {
            it.open("acc", "T1", messages)
            runCurrent()
        }

    @Test
    fun `a stored summary shows without asking the model`() = runTest {
        val fake = FakeAi(stored = done("Stored."))
        val ai = reader(fake)

        assertEquals("Stored.", ai.state.value.summary!!.shownText)
        assertEquals(0, fake.summaries)
    }

    @Test
    fun `nothing stored shows no summary until asked`() = runTest {
        val fake = FakeAi()
        val ai = reader(fake)

        assertNull(ai.state.value.summary)

        ai.summarise()
        runCurrent()

        assertEquals("Anna wants the invoice.", ai.state.value.summary!!.shownText)
    }

    @Test
    fun `a short conversation is not looked up`() = runTest {
        val fake = FakeAi(stored = done("Stored."))
        val ai = reader(fake, messages = 1)

        assertNull(ai.state.value.summary)
        assertTrue(ai.state.value.canSummarise)
    }

    @Test
    fun `a server without AI offers nothing`() = runTest {
        val ai = reader(FakeAi(capability = null))

        assertFalse(ai.state.value.canSummarise)
        assertFalse(ai.state.value.canTranslate)
    }

    @Test
    fun `a refusal becomes a failure with its reason`() = runTest {
        val fake =
            FakeAi(summary = { flow { throw AiRefused("invalidProperties", "tooShort", null) } })
        val ai = reader(fake)

        ai.summarise()
        runCurrent()

        assertTrue(ai.state.value.summary!!.isFailed)
        assertEquals("tooShort", ai.state.value.summary!!.error)
    }

    @Test
    fun `stop drops the summary and tells the server`() = runTest {
        val fake =
            FakeAi(
                summary = {
                    flow {
                        emit(AiJob(id = "j1", status = AiJob.GENERATING))
                        kotlinx.coroutines.awaitCancellation()
                    }
                }
            )
        val ai = reader(fake)

        ai.summarise()
        runCurrent()
        ai.stopSummary()
        runCurrent()

        assertNull(ai.state.value.summary)
        assertEquals(listOf("j1"), fake.stopped)
    }

    @Test
    fun `a translation is asked for once and switched back and forth`() = runTest {
        val fake = FakeAi()
        val ai = reader(fake)

        ai.translate("m1", "M1", "de")
        runCurrent()
        assertEquals("Hallo", ai.state.value.translations["m1"]!!.shownText)
        assertTrue("m1" in ai.state.value.showingTranslation)

        ai.showOriginal("m1")
        ai.translate("m1", "M1", "de")
        runCurrent()

        assertTrue("m1" in ai.state.value.showingTranslation)
        assertEquals(1, fake.translations, "the second time shows what is there")
    }

    @Test
    fun `a failed translation is asked for again`() = runTest {
        val fake = FakeAi(translation = { flow { throw IllegalStateException("offline") } })
        val ai = reader(fake)

        ai.translate("m1", "M1", "de")
        runCurrent()
        assertEquals("unreachable", ai.state.value.translations["m1"]!!.error)

        fake.translation = { flowOf(done("Hallo")) }
        ai.translate("m1", "M1", "de")
        runCurrent()

        assertEquals("Hallo", ai.state.value.translations["m1"]!!.shownText)
    }

    private companion object {
        fun capabilityOf(features: String) =
            AiCapability.from(Json.parseToJsonElement("""{"features":$features}""").jsonObject)

        fun done(text: String) =
            AiJob(
                id = "j",
                status = AiJob.DONE,
                text = text,
                result = Json.parseToJsonElement("""{"text":"$text"}""").jsonObject,
            )
    }
}
