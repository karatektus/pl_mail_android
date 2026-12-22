package de.plmail

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * German says "du", in every module (#210).
 *
 * "Ihr", "Ihnen" and the like are always the formal address. "Sie" is not: it also opens a sentence
 * about a feminine or plural noun ("Diese Liste ist schreibgeschützt: Sie spiegelt …"), so it is
 * only refused where a sentence does not start, and after a verb in the imperative.
 */
class GermanRegisterTest {

    @Test
    fun `no German string addresses the reader formally`() {
        val catalogues =
            root()
                .walkTopDown()
                .onEnter { it.name != "build" && !it.name.startsWith(".") }
                .filter { it.name == "strings.xml" && it.parentFile?.name == "values-de" }
                .toList()

        assertTrue(catalogues.size > 5, "found only $catalogues")

        val formal = catalogues.flatMap { file ->
            file.readLines().filter { FORMAL.containsMatchIn(it) }.map { "${file.path}: $it" }
        }

        assertEquals(emptyList(), formal)
    }

    private fun root(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").exists() }

    private companion object {
        val FORMAL = Regex("""\b(Ihr|Ihre[mnrs]?|Ihnen)\b|(?<![.!?:>“] )(?<!>)\bSie\b""")
    }
}
