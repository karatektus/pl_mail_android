package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.MethodHandle
import de.plmail.jmap.protocol.MethodResults
import de.plmail.jmap.protocol.StateToken
import de.plmail.jmap.tasks.Task
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Tasks on the wire (#130), draft-ietf-jmap-tasks-07 as plMail serves it. Bodies are built to the
 * server's `TaskMapper::toJmap` and `TaskListMapper::toJmap`.
 */
class TaskMethodsTest {

    private fun constructed(body: String) =
        MethodResults.decode(body.encodeToByteArray(), status = 200)

    @Test
    fun `get decodes a task with its plMail properties`() {
        val body =
            """
            {"sessionState":"s","methodResponses":[
              ["Task/get",{"accountId":"1","state":"t9","list":[
                {"id":"42","uid":"u42","taskListIds":{"7":true},"title":"Pay rent",
                 "description":"","start":null,"due":"2026-12-03T00:00:00","timeZone":null,
                 "showWithoutTime":true,"progress":"needs-action","progressUpdated":null,
                 "priority":0,"recurrenceRule":{"@type":"RecurrenceRule","frequency":"monthly"},
                 "alerts":{"a1":{"@type":"Alert","trigger":{"@type":"AbsoluteTrigger","when":"2026-12-03T08:00:00Z"}}},
                 "useDefaultAlerts":false,"sortOrder":3,"relatedTo":null,
                 "plmail.org:parentId":null,"plmail.org:occurrenceOf":null},
                {"id":"43","taskListIds":{"7":true},"title":"Step","progress":"completed",
                 "progressUpdated":"2026-12-02T10:00:00Z","recurrenceRule":null,"alerts":null,
                 "plmail.org:parentId":"42"}
              ],"notFound":[]},"g0"]]}
            """

        val result = constructed(body).result(MethodHandle(TaskGet(AccountId("1")), "g0"))
        val (rent, step) = result.list

        assertEquals("t9", result.state)
        assertEquals("7", rent.taskListId)
        assertEquals("2026-12-03T00:00:00", rent.due)
        assertTrue(rent.showWithoutTime)
        assertTrue(rent.isRepeating)
        assertEquals("2026-12-03T08:00:00Z", rent.remindAt())
        assertNull(rent.parentId)

        assertEquals("42", step.parentId)
        assertFalse(step.isRepeating)
        assertNull(step.remindAt())
        assertEquals("2026-12-02T10:00:00Z", step.progressUpdated)
    }

    @Test
    fun `list get decodes the default list and the synced flag`() {
        val body =
            """
            {"sessionState":"s","methodResponses":[
              ["TaskList/get",{"accountId":"1","state":"l3","list":[
                {"id":"7","name":"Tasks","color":null,"sortOrder":0,"isDefault":true,
                 "myRights":{"mayReadItems":true,"mayWrite":true,"mayDelete":false},
                 "plmail.org:isSynced":false},
                {"id":"8","name":"To Do","sortOrder":1,"isDefault":false,
                 "myRights":{"mayWrite":false},"plmail.org:isSynced":true}
              ],"notFound":[]},"g0"]]}
            """

        val result = constructed(body).result(MethodHandle(TaskListGet(AccountId("1")), "g0"))

        assertTrue(result.list[0].isDefault)
        assertTrue(result.list[0].myRights.mayWrite)
        assertTrue(result.list[1].isSynced)
        assertFalse(result.list[1].myRights.mayWrite)
    }

    @Test
    fun `changes are named by type and empty means nothing more to fetch`() {
        val method = TaskChanges(TaskChanges.TASK_LIST, AccountId("1"), StateToken("l3"))

        assertEquals("TaskList/changes", method.name)
        assertEquals("l3", method.arguments()["sinceState"]?.jsonPrimitive?.content)
        assertTrue(TaskChangesResult().isEmpty)
        assertFalse(TaskChangesResult(hasMoreChanges = true).isEmpty)
        assertFalse(TaskChangesResult(updated = listOf("1")).isEmpty)
    }

    @Test
    fun `a new task from My Day is due that day, without a time`() {
        val created = TaskSet.newTask("Call", "7", dueDay = "2026-12-03")

        assertEquals("2026-12-03T00:00:00", created["due"]?.jsonPrimitive?.content)
        assertEquals("true", created["showWithoutTime"]?.jsonPrimitive?.content)
        assertEquals("true", created["taskListIds"]?.jsonObject?.get("7")?.jsonPrimitive?.content)
        assertNull(created["plmail.org:parentId"])
    }

    @Test
    fun `a step names its task`() {
        val step = TaskSet.newTask("Buy stamps", "7", parentId = "42")

        assertEquals("42", step["plmail.org:parentId"]?.jsonPrimitive?.content)
        assertNull(step["due"])
    }

    private fun task(rule: String?, raw: String? = null): Task {
        val body =
            """
            {"sessionState":"s","methodResponses":[
              ["Task/get",{"accountId":"1","state":"t","list":[
                {"id":"1","title":"t","recurrenceRule":${rule ?: "null"}${raw?.let { ",\"plmail.org:rrule\":\"$it\"" } ?: ""}}
              ],"notFound":[]},"g0"]]}
            """

        return constructed(body).result(MethodHandle(TaskGet(AccountId("1")), "g0")).list.single()
    }

    @Test
    fun `a plain rule repeats by its frequency, anything more is custom, none is null`() {
        assertEquals("weekly", task("""{"@type":"RecurrenceRule","frequency":"weekly"}""").repeat)
        assertEquals(
            Task.REPEAT_CUSTOM,
            task("""{"@type":"RecurrenceRule","frequency":"weekly","interval":2}""").repeat,
        )
        assertEquals(
            Task.REPEAT_CUSTOM,
            task("""{"@type":"RecurrenceRule","frequency":"hourly"}""").repeat,
        )
        // A rule the server could not say as JSCalendar still repeats.
        assertEquals(Task.REPEAT_CUSTOM, task(null, raw = "FREQ=WEEKLY;BYSETPOS=-1").repeat)
        assertTrue(task(null, raw = "FREQ=WEEKLY;BYSETPOS=-1").isRepeating)
        assertNull(task(null).repeat)
        assertFalse(task(null).isRepeating)
    }

    @Test
    fun `a patch names only what it was given`() {
        assertTrue(TaskPatch().isEmpty)

        val patch = TaskPatch().title("Pay rent").build()

        assertEquals(setOf("title"), patch.keys)
    }

    @Test
    fun `a due day is midnight without a time, a due time is wall clock in a zone`() {
        val day = TaskPatch().due("2026-12-03").build()
        assertEquals("2026-12-03T00:00:00", day["due"]?.jsonPrimitive?.content)
        assertEquals("true", day["showWithoutTime"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, day["timeZone"])

        val timed = TaskPatch().due("2026-12-03", "09:30", "Europe/Berlin").build()
        assertEquals("2026-12-03T09:30:00", timed["due"]?.jsonPrimitive?.content)
        assertEquals("false", timed["showWithoutTime"]?.jsonPrimitive?.content)
        assertEquals("Europe/Berlin", timed["timeZone"]?.jsonPrimitive?.content)

        assertEquals<Map<String, Any>>(mapOf("due" to JsonNull), TaskPatch().due(null).build())
    }

    @Test
    fun `a reminder is one absolute alert, and none is null`() {
        val alerts = TaskPatch().remindAt("2026-12-03T08:00:00Z").build()["alerts"]?.jsonObject

        val trigger = alerts?.values?.single()?.jsonObject?.get("trigger")?.jsonObject
        assertEquals("AbsoluteTrigger", trigger?.get("@type")?.jsonPrimitive?.content)
        assertEquals("2026-12-03T08:00:00Z", trigger?.get("when")?.jsonPrimitive?.content)

        assertEquals(JsonNull, TaskPatch().remindAt(null).build()["alerts"])
    }

    @Test
    fun `a repeat is a plain JSCalendar rule, and a move names one list`() {
        val rule = TaskPatch().repeat("monthly").build()["recurrenceRule"]?.jsonObject
        assertEquals("monthly", rule?.get("frequency")?.jsonPrimitive?.content)
        assertEquals(setOf("@type", "frequency"), rule?.keys)
        assertEquals(JsonNull, TaskPatch().repeat(null).build()["recurrenceRule"])

        val moved = TaskPatch().list("8").build()["taskListIds"]?.jsonObject
        assertEquals(setOf("8"), moved?.keys)
    }

    @Test
    fun `a custom rule cannot be written from a patch`() {
        assertFailsWith<IllegalArgumentException> { TaskPatch().repeat(Task.REPEAT_CUSTOM) }
    }
}
