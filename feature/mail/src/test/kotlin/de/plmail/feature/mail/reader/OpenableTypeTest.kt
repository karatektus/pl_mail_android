package de.plmail.feature.mail.reader

import kotlin.test.Test
import kotlin.test.assertEquals

/** #103: a PDF labelled as bare bytes still reaches a PDF reader. */
class OpenableTypeTest {

    private val types = mapOf("pdf" to "application/pdf", "ics" to "text/calendar")

    private fun of(type: String?, name: String?) = openableType(type, name) { types[it] }

    @Test
    fun `a PDF labelled octet-stream goes by its extension`() {
        assertEquals("application/pdf", of("application/octet-stream", "Rechnung.PDF"))
    }

    @Test
    fun `a missing type goes by the extension too`() {
        assertEquals("text/calendar", of(null, "invite.ics"))
    }

    @Test
    fun `a specific type is kept even if the extension says otherwise`() {
        assertEquals("image/png", of("image/png", "scan.pdf"))
    }

    @Test
    fun `parameters and case do not hide a generic type`() {
        assertEquals("application/pdf", of("Application/Octet-Stream; name=a.pdf", "a.pdf"))
    }

    @Test
    fun `an old spelling of PDF is offered as a PDF`() {
        assertEquals("application/pdf", of("application/x-pdf", "invoice.pdf"))
        assertEquals("application/pdf", of("application/acrobat", null))
    }

    @Test
    fun `an unknown extension keeps the generic type`() {
        assertEquals("application/octet-stream", of("application/octet-stream", "data.xyz"))
        assertEquals("application/octet-stream", of("", "no-extension"))
    }
}
