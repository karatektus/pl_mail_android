package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.AiCapability
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** #184: what `AiJob/set` and `AiJob/get` send and read, and the capability they depend on. */
class AiJobMethodsTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(text: String) = json.parseToJsonElement(text).jsonObject

    @Test
    fun `create names the feature and its input under one creation id`() {
        val input = buildJsonObject { put("emailId", "M1") }
        val job =
            AiJobCreate(AccountId("a1"), "translation", input)
                .arguments()["create"]!!
                .jsonObject[AiJobCreate.CREATION_ID]!!
                .jsonObject

        assertEquals("translation", job["feature"]!!.jsonPrimitive.content)
        assertEquals("M1", job["input"]!!.jsonObject["emailId"]!!.jsonPrimitive.content)
        assertFalse("onlyStored" in job, "absent means the model may be asked")

        val stored =
            AiJobCreate(AccountId("a1"), "summary", input, onlyStored = true)
                .arguments()["create"]!!
                .jsonObject[AiJobCreate.CREATION_ID]!!
                .jsonObject
        assertEquals("true", stored["onlyStored"]!!.jsonPrimitive.content)
    }

    @Test
    fun `stop destroys the jobs`() {
        val arguments = AiJobStop(AccountId("a1"), listOf("j1")).arguments()

        assertEquals(
            listOf("j1"),
            arguments["destroy"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun `a refusal carries plMail's reason`() {
        val result =
            AiJobCreate(AccountId("a1"), "summary", buildJsonObject {})
                .decode(
                    json,
                    parse(
                        """{"notCreated":{"job":{"type":"invalidProperties","reason":"tooShort",
                        "description":"Too short."}}}"""
                    ),
                )

        assertNull(result.created)
        assertEquals("tooShort", result.notCreated!!["job"]!!.reason)
    }

    @Test
    fun `a finished job reads its result as plain fields`() {
        val job =
            AiJobGet(AccountId("a1"), listOf("j1"))
                .decode(
                    json,
                    parse(
                        """{"list":[{"id":"j1","feature":"translation","status":"done","text":"Hallo",
                        "result":{"text":"Hallo","fromLabel":"English","fresh":true,"missing":null},
                        "error":null,"created":"2026-12-04T10:00:00Z"}],"notFound":[]}"""
                    ),
                )
                .list
                .single()

        assertTrue(job.isFinished)
        assertEquals(
            mapOf("text" to "Hallo", "fromLabel" to "English", "fresh" to "true"),
            job.resultFields,
        )
    }

    @Test
    fun `a running job is not finished`() {
        assertFalse(AiJob(status = AiJob.WAITING).isFinished)
        assertFalse(AiJob(status = AiJob.GENERATING).isFinished)
        assertTrue(AiJob(status = AiJob.FAILED).isFinished)
    }

    @Test
    fun `the capability lists only what is switched on, and keeps features it does not know`() {
        val capability =
            AiCapability.from(
                parse(
                    """{"features":{"writing":{"tasks":["reply","shorten"],"systemPrompt":"Brief.",
                    "readsReply":true},"summary":{"minMessages":3},"notes":{"x":1}}}"""
                )
            )

        assertEquals(listOf("reply", "shorten"), capability.writing!!.tasks)
        assertEquals("Brief.", capability.writing!!.systemPrompt)
        assertEquals(3, capability.summary!!.minMessages)
        assertNull(capability.translation, "off for this person")
        assertTrue("notes" in capability.features, "a later feature is kept, not dropped")
    }

    @Test
    fun `an empty capability offers nothing`() {
        val capability = AiCapability.from(parse("""{"features":{}}"""))

        assertNull(capability.writing)
        assertNull(capability.summary)
    }
}
