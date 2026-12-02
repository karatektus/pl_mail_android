package de.plmail.jmap.methods

import de.plmail.jmap.Fixture
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.JmapError
import de.plmail.jmap.protocol.MethodHandle
import de.plmail.jmap.protocol.MethodResults
import de.plmail.jmap.protocol.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Templates on the wire (pl_mail#26), against bodies captured from a v0.5.0 test stack on
 * 2026-12-02 with the demo seed (`app:test:seed-demo`): six templates, one folder.
 */
class TemplateMethodsTest {

    private fun results(fixture: String) =
        MethodResults.decode(Fixture.read(fixture).encodeToByteArray(), status = 200)

    @Test
    fun `the session carries the vocabulary`() {
        val session = Fixture.decode<Session>("session-templates.json")
        val templates = assertNotNull(session.templates)

        assertEquals(
            listOf(
                "recipient.first_name",
                "recipient.name",
                "recipient.email",
                "sender.name",
                "sender.email",
                "signature",
                "date",
            ),
            templates.variables.map { it.name },
        )
        assertEquals(
            listOf("recipient.first_name", "recipient.name", "recipient.email"),
            templates.variables.filter { it.isRecipient }.map { it.name },
        )
        assertEquals(
            listOf("short", "medium", "long", "full", "weekday", "iso"),
            templates.dateFormats,
        )
        assertEquals(listOf("d", "w", "m"), templates.dateOffsetUnits)
        assertEquals(255, templates.maxNameLength)
    }

    @Test
    fun `an older session has no templates`() {
        assertNull(Fixture.decode<Session>("session.json").templates)
    }

    @Test
    fun `get and folder get take no accountId`() {
        // Per user: an accountId argument is refused with invalidArguments.
        assertEquals(setOf("ids"), TemplateGet().arguments().keys)
        assertEquals(JsonNull, TemplateGet().arguments()["ids"])
        assertEquals(setOf("ids"), TemplateFolderGet().arguments().keys)
        assertEquals(listOf(Capability.CORE, Capability.TEMPLATES), Capability.USING_TEMPLATES)
    }

    @Test
    fun `get decodes templates, their filing and their stored tokens`() {
        val list = results("template-get.json").result(MethodHandle(TemplateGet(), "t0")).list

        assertEquals(6, list.size)

        val reminder = list.single { it.id == "2" }
        assertEquals("Invoice reminder", reminder.name)
        assertEquals("1", reminder.accountId)
        assertEquals("1", reminder.folderId)
        // The subject carries its tokens raw…
        assertEquals("Reminder: invoice from {{date|offset=-14d|format=medium}}", reminder.subject)
        // …while the sanitised body escapes `=` and `+` inside them.
        assertTrue("{{date|offset&#61;-14d|format&#61;long}}" in reminder.htmlBody)

        val outOfOffice = list.single { it.id == "5" }
        assertNull(outOfOffice.accountId, "top level")
        assertNull(outOfOffice.folderId)
        assertNull(list.single { it.id == "4" }.subject)
    }

    @Test
    fun `folder get decodes the folders the user made`() {
        val folders =
            results("template-get.json").result(MethodHandle(TemplateFolderGet(), "f0")).list

        assertEquals(listOf(TemplateFolder("1", "Quotes and invoices", "1", null)), folders)
    }

    @Test
    fun `render sends the From account, the identity and the first recipient`() {
        val arguments =
            TemplateRender(
                    id = "12",
                    accountId = "3",
                    identityId = "7",
                    recipient = TemplateRecipient("Dana Whitfield", "dana@example.org"),
                )
                .arguments()

        assertEquals("12", arguments["id"]?.jsonPrimitive?.content)
        assertEquals("3", arguments["accountId"]?.jsonPrimitive?.content)
        assertEquals("7", arguments["identityId"]?.jsonPrimitive?.content)
        val recipient = assertNotNull(arguments["recipient"]?.jsonObject)
        assertEquals("Dana Whitfield", recipient["name"]?.jsonPrimitive?.content)
        assertEquals("dana@example.org", recipient["email"]?.jsonPrimitive?.content)

        val bare = TemplateRender("12", "3").arguments()
        assertEquals(setOf("id", "accountId"), bare.keys)

        // A typed address has no name; none is invented.
        val nameless =
            TemplateRender("12", "3", recipient = TemplateRecipient(null, "dana@example.org"))
                .arguments()["recipient"]!!
                .jsonObject
        assertEquals(setOf("email"), nameless.keys)
    }

    @Test
    fun `render with a recipient leaves nothing open`() {
        val rendered =
            results("template-render.json").result(MethodHandle(TemplateRender("2", "1"), "r0"))

        assertTrue(rendered.htmlBody.startsWith("<p>Hi Dana,</p>"), "surname-first name answered")
        assertEquals("Reminder: invoice from Nov 18, 2026", rendered.subject)
        assertTrue(rendered.openVariables.isEmpty())
        assertFalse("{{" in rendered.htmlBody)
    }

    @Test
    fun `render without a name leaves the first name open, marked`() {
        val rendered =
            results("template-render-open.json")
                .result(MethodHandle(TemplateRender("2", "1"), "r0"))

        assertEquals(listOf("recipient.first_name"), rendered.openVariables)
        assertTrue(
            "<span data-pl-var=\"recipient.first_name\">First name</span>" in rendered.htmlBody
        )
        assertTrue(rendered.textBody.startsWith("Hi {{recipient.first_name}},"))
    }

    @Test
    fun `render of a template that does not exist is a method error`() {
        val results = results("template-render-no-recipient.json")

        assertEquals(
            listOf("recipient.first_name"),
            results.result(MethodHandle(TemplateRender("2", "1"), "r0")).openVariables,
        )
        assertFailsWith<JmapError> { results.result(MethodHandle(TemplateRender("99", "1"), "r1")) }
    }

    @Test
    fun `render brings the signature as one marked block`() {
        val signed =
            results("template-render-signature.json")
                .result(MethodHandle(TemplateRender("1", "1"), "r0"))

        assertTrue(
            signed.htmlBody.endsWith(
                "<div class=\"pl-signature\" data-pl-signature><p>Demo<br />Workshop Demo &amp; Sons</p></div>"
            )
        )

        val pinned =
            results("template-render-pinned.json")
                .result(MethodHandle(TemplateRender("x", "2"), "r0"))

        assertTrue("data-pl-signature data-pl-signature-pinned" in pinned.htmlBody)
    }

    @Test
    fun `a template in a folder is sent with the folder alone`() {
        val create =
            TemplateSet(
                    create =
                        mapOf(
                            "a" to
                                TemplateFields(
                                    name = "Reminder",
                                    subject = "",
                                    htmlBody = "<p>Hi</p>",
                                    placement = TemplatePlacement(accountId = "1", folderId = "4"),
                                )
                        )
                )
                .arguments()["create"]!!
                .jsonObject["a"]!!
                .jsonObject

        assertEquals("4", create["folderId"]?.jsonPrimitive?.content)
        // The server fills the account in from the folder and refuses a pair
        // that disagrees, so the account is not sent beside a folder.
        assertFalse("accountId" in create)
        assertEquals(JsonNull, create["subject"], "an empty subject is no subject")
    }

    @Test
    fun `a template at the top of an account clears its folder`() {
        val fields =
            TemplateFields(placement = TemplatePlacement(accountId = "1", folderId = null)).toJson()

        assertEquals(JsonNull, fields["folderId"])
        assertEquals("1", fields["accountId"]?.jsonPrimitive?.content)
        assertEquals(setOf("folderId", "accountId"), fields.keys, "a move sends nothing else")

        val topLevel = TemplateFields(placement = TemplatePlacement()).toJson()
        assertEquals(JsonNull, topLevel["accountId"])
    }

    @Test
    fun `an update sends only what changed`() {
        val update =
            TemplateSet(update = mapOf("7" to TemplateFields(name = "Renamed")))
                .arguments()["update"]!!
                .jsonObject["7"]!!
                .jsonObject

        assertEquals(setOf("name"), update.keys)
    }

    @Test
    fun `create answers with what the server stored`() {
        val result = results("template-set-create.json").result(MethodHandle(TemplateSet(), "s0"))

        val created = assertNotNull(result.created["a"])
        assertEquals("7", created["id"]?.jsonPrimitive?.content)
        // Filled in from folder 1, which belongs to account 1.
        assertEquals("1", created["accountId"]?.jsonPrimitive?.content)
        // The sanitiser took the handler and the script out.
        assertEquals(
            "<p>Hi {{recipient.first_name}}</p>",
            created["htmlBody"]?.jsonPrimitive?.content,
        )

        assertEquals("invalidProperties", result.notCreated["b"]?.type)
        assertEquals("invalidProperties", result.refusal?.type)
    }

    @Test
    fun `update and destroy`() {
        val updated = results("template-set-update.json").result(MethodHandle(TemplateSet(), "s0"))
        assertTrue("7" in updated.updated)
        assertNull(updated.refusal)

        val destroyed =
            results("template-set-destroy.json").result(MethodHandle(TemplateSet(), "s0"))
        assertEquals(listOf("7"), destroyed.destroyed)
        assertEquals("notFound", destroyed.notDestroyed["999"]?.type)
    }

    @Test
    fun `folder set creates, renames and destroys`() {
        val arguments =
            TemplateFolderSet(
                    create =
                        mapOf(
                            "p" to NewTemplateFolder("Top", accountId = "2"),
                            "c" to NewTemplateFolder("Child", accountId = "2", parentId = "#p"),
                        ),
                    rename = mapOf("5" to "Renamed"),
                    destroy = listOf("6"),
                )
                .arguments()

        val create = arguments["create"]!!.jsonObject
        assertEquals("2", create["p"]!!.jsonObject["accountId"]?.jsonPrimitive?.content)
        assertEquals("#p", create["c"]!!.jsonObject["parentId"]?.jsonPrimitive?.content)
        assertFalse("accountId" in create["c"]!!.jsonObject, "a parent decides the account")
        assertEquals(
            "Renamed",
            arguments["update"]!!.jsonObject["5"]!!.jsonObject["name"]?.jsonPrimitive?.content,
        )
        assertEquals("6", arguments["destroy"]!!.jsonArray.single().jsonPrimitive.content)

        val result =
            results("template-folder-set-create.json")
                .result(MethodHandle(TemplateFolderSet(), "s0"))
        assertEquals("2", result.created["c"]?.get("parentId")?.jsonPrimitive?.content)
        assertEquals("2", result.created["c"]?.get("accountId")?.jsonPrimitive?.content)
    }
}
