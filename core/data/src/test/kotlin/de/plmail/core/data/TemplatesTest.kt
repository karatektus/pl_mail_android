package de.plmail.core.data

import de.plmail.jmap.methods.Template
import de.plmail.jmap.methods.TemplateFolder
import de.plmail.jmap.protocol.TemplatesCapability
import kotlin.test.Test
import kotlin.test.assertEquals

class TemplatesTest {

    // The server's own examples (TemplateRecipientFillerTest), so the two
    // implementations of the rule cannot drift apart unnoticed.
    @Test
    fun `a first name is the first word, or what follows the comma`() {
        fun first(name: String?) =
            TemplateRecipientValues.of(name, "dana@example.org")[TemplateRecipientValues.FIRST_NAME]

        assertEquals("Dana", first("Dana Whitfield"))
        assertEquals("Dana", first("Whitfield, Dana"))
        assertEquals("Dana", first("  Dana   Maria Whitfield "))
        assertEquals(
            "Dana Whitfield",
            TemplateRecipientValues.of("Whitfield, Dana", null)[TemplateRecipientValues.NAME],
        )
    }

    @Test
    fun `nothing is guessed from an address`() {
        val values = TemplateRecipientValues.of(null, "dana.whitfield@example.org")

        assertEquals("", values[TemplateRecipientValues.FIRST_NAME])
        assertEquals("", values[TemplateRecipientValues.NAME])
        assertEquals("dana.whitfield@example.org", values[TemplateRecipientValues.EMAIL])

        // A name that is really an address is no name.
        assertEquals(
            "",
            TemplateRecipientValues.of("dana@example.org", "dana@example.org")[
                    TemplateRecipientValues.FIRST_NAME],
        )
    }

    private val library =
        TemplateLibrary(
            templates =
                listOf(
                    Template("1", "Quote follow-up", accountId = "1", folderId = "1"),
                    Template("2", "Away", accountId = null),
                    Template("3", "Billing", accountId = "2"),
                    Template("4", "Agenda", accountId = "1"),
                    Template("5", "Thanks"),
                ),
            folders =
                listOf(
                    TemplateFolder("1", "Quotes", accountId = "1"),
                    TemplateFolder("2", "Old quotes", accountId = "1", parentId = "1"),
                    TemplateFolder("3", "Loose", accountId = null),
                ),
            accounts =
                listOf(
                    TemplateAccount("s/1", "1", "you@example.com"),
                    TemplateAccount("s/2", "2", "office@example.com"),
                ),
            capability = TemplatesCapability(),
        )

    @Test
    fun `the picker lists the From account's first, then the top level, then the rest`() {
        assertEquals(
            listOf("4", "1", "2", "5", "3"),
            library.forPicker(accountId = "1").map { it.id },
        )
        assertEquals(listOf("3", "2", "5", "4", "1"), library.forPicker("2").map { it.id })
        assertEquals(listOf("4"), library.forPicker("1", " agen").map { it.id })
    }

    @Test
    fun `the tree puts each template and folder where it is filed`() {
        val tree = library.tree()

        // Top level: the loose folder first, then the loose templates by name.
        assertEquals(
            listOf(
                "folder:Loose",
                "Away",
                "Thanks",
                "account:you@example.com",
                "account:office@example.com",
            ),
            tree.map {
                when (it) {
                    is TemplateNode.Folder -> "folder:${it.folder.name}"
                    is TemplateNode.Leaf -> it.template.name
                    is TemplateNode.Account -> "account:${it.account.name}"
                }
            },
        )

        val you = tree.filterIsInstance<TemplateNode.Account>().first()
        val quotes = you.children.first() as TemplateNode.Folder
        assertEquals("Quotes", quotes.folder.name)
        assertEquals("Old quotes", (quotes.children.first() as TemplateNode.Folder).folder.name)
        assertEquals("Quote follow-up", (quotes.children[1] as TemplateNode.Leaf).template.name)
        assertEquals("Agenda", (you.children[1] as TemplateNode.Leaf).template.name)
    }

    @Test
    fun `placements are every spot in tree order`() {
        assertEquals(
            listOf(
                "null/null/0",
                "null/3/1",
                "1/null/0",
                "1/1/1",
                "1/2/2",
                "2/null/0",
            ),
            library.placements().map { "${it.accountId}/${it.folderId}/${it.depth}" },
        )
    }
}
