package de.plmail.feature.mail.reader

/**
 * The type an attachment is handed to other apps as (#103).
 *
 * The part's own type where it says something, and otherwise the type of the file's extension.
 * Scanners, accounting tools and some mailers label every attachment `application/octet-stream`. A
 * PDF reader registers for `application/pdf`, not for that, so the "Open with" chooser for such a
 * PDF listed nothing, while the file manager, which goes by the extension, opened it fine.
 *
 * [byExtension] is `MimeTypeMap` on a device, and a plain map in a test.
 */
internal fun openableType(type: String?, name: String?, byExtension: (String) -> String?): String {
    val stated = type?.substringBefore(';')?.trim()?.lowercase().orEmpty()

    if (stated.isNotEmpty() && stated !in UNINFORMATIVE) return stated

    val extension = name?.substringAfterLast('.', "")?.trim()?.lowercase().orEmpty()
    val guessed = extension.takeIf { it.isNotEmpty() }?.let(byExtension)

    return guessed ?: stated.ifEmpty { GENERIC }
}

private const val GENERIC = "application/octet-stream"

/** The labels that only say "some bytes". */
private val UNINFORMATIVE =
    setOf(
        GENERIC,
        "binary/octet-stream",
        "application/binary",
        "application/download",
        "application/x-download",
        "application/force-download",
        "application/unknown",
    )
