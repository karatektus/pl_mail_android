package de.plmail.core.data

import kotlin.test.Test
import kotlin.test.assertEquals

/** #184: the draft as the model reads it, and the model's text back as the editor's HTML. */
class AiTextTest {

    @Test
    fun `the draft keeps its paragraphs and line breaks`() {
        assertEquals(
            "Hi Anna,\n\nthe invoice\nis attached.\n\nBye",
            AiRepository.plainText(
                "<p>Hi Anna,</p><p>the invoice<br>is attached.</p><div>Bye</div>"
            ),
        )
    }

    @Test
    fun `an inserted answer reads back as it was written`() {
        val text = "Hi Anna,\n\nthe invoice\nis attached."

        assertEquals(text, AiRepository.plainText(AiRepository.html(text)))
    }

    @Test
    fun `an empty editor is no draft`() {
        assertEquals("", AiRepository.plainText(""))
        assertEquals("", AiRepository.plainText("<p><br></p>"))
    }

    @Test
    fun `the model's text becomes paragraphs, escaped`() {
        assertEquals(
            "<p>Hello &lt;Anna&gt; &amp; Ben,</p><p><br></p><p>see you<br>soon</p>",
            AiRepository.html("Hello <Anna> & Ben,\n\nsee you\nsoon\n"),
        )
    }
}
