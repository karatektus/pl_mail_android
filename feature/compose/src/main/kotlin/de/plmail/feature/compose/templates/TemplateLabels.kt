package de.plmail.feature.compose.templates

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import de.plmail.feature.compose.R

/**
 * What a variable is called on screen — on a chip, in a preview, in the Insert variable menu.
 *
 * Keyed by the stored token, arguments and all, so a date chip can say which date it is: "Date
 * (+7d, long)" is the difference between the invoice date and the due date in one template.
 */
class TemplateLabels(
    private val names: Map<String, String>,
    private val dateFormats: Map<String, String>,
    private val signatureNamed: String,
) {
    fun of(token: String): String {
        val parts = token.split('|')
        val name = parts.first().trim()
        val base = names[name] ?: return "{{$token}}"
        val arguments =
            parts.drop(1).associate { it.substringBefore('=').trim() to it.substringAfter('=', "") }

        val details =
            when (name) {
                "date" ->
                    listOfNotNull(
                        arguments["offset"]?.takeIf { it.isNotBlank() },
                        arguments["format"]?.let { format ->
                            dateFormats[format] ?: format.removePrefix("pattern:")
                        },
                    )
                "signature" -> if (arguments.isEmpty()) emptyList() else listOf(signatureNamed)
                else -> emptyList()
            }

        return if (details.isEmpty()) base else "$base (${details.joinToString(", ")})"
    }

    /** The label for a variable by name alone, for the Insert variable menu. */
    fun name(variable: String): String = names[variable] ?: variable

    /** The label of a named date format, for the date variable's settings. */
    fun dateFormat(format: String): String = dateFormats[format] ?: format

    /**
     * A template body as a line of plain text, for the picker's preview: tags gone, variables by
     * their names.
     */
    fun preview(htmlBody: String): String =
        htmlBody
            .replace(Regex("</p>|<br\\s*/?>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), "")
            .replace(Regex("\\{\\{([^\\{\\}]+)\\}\\}")) { of(unescape(it.groupValues[1])) }
            .let(::unescape)
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun unescape(text: String): String =
        text
            .replace(Regex("&#(\\d+);")) {
                it.groupValues[1].toIntOrNull()?.let { code -> String(Character.toChars(code)) }
                    ?: it.value
            }
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
}

@Composable
fun templateLabels(): TemplateLabels =
    TemplateLabels(
        names =
            mapOf(
                "recipient.first_name" to stringResource(R.string.template_var_first_name),
                "recipient.name" to stringResource(R.string.template_var_full_name),
                "recipient.email" to stringResource(R.string.template_var_recipient_email),
                "sender.name" to stringResource(R.string.template_var_your_name),
                "sender.email" to stringResource(R.string.template_var_your_email),
                "signature" to stringResource(R.string.template_var_signature),
                "date" to stringResource(R.string.template_var_date),
            ),
        dateFormats =
            mapOf(
                "short" to stringResource(R.string.template_date_short),
                "medium" to stringResource(R.string.template_date_medium),
                "long" to stringResource(R.string.template_date_long),
                "full" to stringResource(R.string.template_date_full),
                "weekday" to stringResource(R.string.template_date_weekday),
                "iso" to stringResource(R.string.template_date_iso),
            ),
        signatureNamed = stringResource(R.string.template_signature_named),
    )
