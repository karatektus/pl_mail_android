package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.MethodHandle
import de.plmail.jmap.protocol.MethodResults
import de.plmail.jmap.protocol.StateToken
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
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
}
