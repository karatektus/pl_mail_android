package de.plmail.feature.calendar

import kotlin.test.Test
import kotlin.test.assertEquals

class LinkPiecesTest {

    @Test
    fun `words before a bracketed address lead there, and the address is not shown`() {
        assertEquals(
            listOf(
                TextPiece("Hi,\n"),
                TextPiece("Join the meeting", "https://teams.example/j/1"),
                TextPiece("\nBye"),
            ),
            linkPieces("Hi,\nJoin the meeting<https://teams.example/j/1>\nBye"),
        )
    }

    @Test
    fun `two links on one line keep their own words`() {
        val pieces = linkPieces("Options<https://a.example> | Reset PIN<https://b.example>")

        assertEquals(
            listOf("Options" to "https://a.example", "Reset PIN" to "https://b.example"),
            pieces.mapNotNull { piece -> piece.url?.let { piece.text to it } },
        )
        assertEquals("Options | Reset PIN", pieces.joinToString("") { it.text })
    }

    @Test
    fun `an address on its own is a link without the sentence's full stop`() {
        assertEquals(
            listOf(
                TextPiece("See "),
                TextPiece("https://example.org/a", "https://example.org/a"),
                TextPiece("."),
            ),
            linkPieces("See https://example.org/a."),
        )
    }

    @Test
    fun `an address given twice is written once`() {
        assertEquals(
            listOf(TextPiece("https://example.org", "https://example.org")),
            linkPieces("https://example.org<https://example.org>"),
        )
    }

    @Test
    fun `a rule of underscores is dropped`() {
        assertEquals(listOf(TextPiece("Agenda\nBudget")), linkPieces("Agenda\n________\nBudget"))
    }
}
