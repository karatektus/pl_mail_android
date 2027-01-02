package de.plmail.feature.mail.reader

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.Formatter
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import de.plmail.core.database.AttachmentEntity
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.feature.mail.R
import de.plmail.jmap.methods.ArchiveEntry
import de.plmail.jmap.methods.ArchiveListing
import de.plmail.jmap.methods.AttachmentPreview
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

/** An attachment the server can show, and what it showed. */
data class ShownPreview(val attachment: AttachmentEntity, val preview: AttachmentPreview)

/**
 * An attachment shown in the app (#285, #286, pl_mail#1404): a document, spreadsheet, text or slide
 * file as the web's viewer draws it, in a WebView, or an archive's listing drawn here.
 *
 * The server read the file; this screen only shows what it made of it. Its own bar carries the
 * file's name, Open with and Save, because the page has neither: the same choices the attachment
 * offered before there was a viewer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentPreviewDialog(
    shown: ShownPreview,
    onClose: () -> Unit,
    onOpenWith: () -> Unit,
    onSave: () -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        // Full screen, and the insets on the content: see MessageSourceSheet.
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        val isDark = PlMailTheme.colors.isDark

        LaunchedEffect(view, isDark) {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !isDark
            }
        }

        Surface(color = PlMailTheme.colors.surface, modifier = Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = PlMailTheme.colors.surface,
                topBar = {
                    TopAppBar(
                        colors =
                            TopAppBarDefaults.topAppBarColors(
                                containerColor = PlMailTheme.colors.surface,
                                scrolledContainerColor = PlMailTheme.colors.surface,
                                titleContentColor = PlMailTheme.colors.ink,
                                navigationIconContentColor = PlMailTheme.colors.inkSoft,
                                actionIconContentColor = PlMailTheme.colors.inkSoft,
                            ),
                        title = {
                            Text(
                                text =
                                    shown.attachment.name
                                        ?: stringResource(R.string.attachment_unnamed),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onClose) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.preview_close),
                                )
                            }
                        },
                        actions = {
                            IconButton(onClick = onOpenWith) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                    contentDescription =
                                        stringResource(R.string.attachment_open_with),
                                )
                            }
                            IconButton(onClick = onSave) {
                                Icon(
                                    imageVector = Icons.Outlined.Download,
                                    contentDescription =
                                        stringResource(
                                            R.string.attachment_save_named,
                                            shown.attachment.name.orEmpty(),
                                        ),
                                )
                            }
                        },
                    )
                },
            ) { insets ->
                Box(modifier = Modifier.fillMaxSize().padding(insets)) {
                    val archive = shown.preview.archive
                    val url = shown.preview.url

                    when {
                        archive != null -> ArchiveList(archive)
                        url != null -> PreviewPage(url)
                    }
                }
            }
        }
    }
}

/**
 * The web viewer's page, with the app's theme, language and text size on it.
 *
 * Nothing runs on it: JavaScript is off, as the page draws everything on the server, and there is
 * no file or content access. The page's own links (its sheet tabs) stay in the view; a link out of
 * the document goes to the browser, never into this view with the grant's page behind it.
 */
@Composable
private fun PreviewPage(url: String) {
    val context = LocalContext.current
    val isDark = PlMailTheme.colors.isDark
    val textSize = (LocalDensity.current.fontScale * 100).roundToInt()
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    var isLoading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }

    val address =
        remember(url, isDark, textSize, locale) {
            Uri.parse(url)
                .buildUpon()
                .appendQueryParameter("theme", if (isDark) "dark" else "light")
                .appendQueryParameter("lang", serverLocale(locale))
                .appendQueryParameter("textSize", textSize.toString())
                .build()
        }

    if (failed) {
        Message(stringResource(R.string.preview_failed))
        return
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { viewContext ->
            WebView(viewContext).apply {
                // AndroidView's default is wrap-content, under which the page's viewport is as
                // tall as its content: the sheet, drawn at 100% height, collapses to nothing.
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                setBackgroundColor(android.graphics.Color.TRANSPARENT)

                webViewClient =
                    object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: WebResourceRequest,
                        ): Boolean {
                            val target = request.url

                            if (
                                target.host == address.host &&
                                    target.path.orEmpty().startsWith(PAGE_PATH)
                            ) {
                                return false
                            }

                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, target)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }

                            return true
                        }

                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                            isLoading = true
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            isLoading = false
                        }

                        // An expired or withdrawn grant is a 404 for the page itself;
                        // a missing picture inside it is not worth a word.
                        override fun onReceivedHttpError(
                            view: WebView,
                            request: WebResourceRequest,
                            errorResponse: WebResourceResponse,
                        ) {
                            if (request.isForMainFrame) failed = true
                        }
                    }

                loadUrl(address.toString())
            }
        },
    )

    if (isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(32.dp))
        }
    }
}

/** What is in an archive, as the web lists it: a tree by indent, sizes and dates. */
@Composable
private fun ArchiveList(listing: ArchiveListing) {
    val context = LocalContext.current
    val dates = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT) }
    val zone = remember { ZoneId.systemDefault() }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp, 12.dp)) {
                Text(
                    text =
                        pluralStringResource(
                            if (listing.complete) R.plurals.archive_summary
                            else R.plurals.archive_summary_partial,
                            listing.files,
                            listing.files,
                            Formatter.formatShortFileSize(context, listing.size),
                        ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlMailTheme.colors.inkSoft,
                )
                if (listing.encrypted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(R.string.archive_encrypted),
                            style = MaterialTheme.typography.bodySmall,
                            color = PlMailTheme.colors.inkSoft,
                        )
                    }
                }
            }
        }

        if (listing.entries.isEmpty()) {
            item { Message(stringResource(R.string.archive_empty)) }
        }

        items(listing.entries, key = { it.path }) { entry -> ArchiveRow(entry, dates, zone) }

        if (listing.truncated) {
            item {
                Text(
                    text = stringResource(R.string.archive_truncated),
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkSoft,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun ArchiveRow(entry: ArchiveEntry, dates: DateTimeFormatter, zone: ZoneId) {
    val context = LocalContext.current
    val modified =
        remember(entry.modified) {
            entry.modified
                ?.let { runCatching { Instant.parse(it) }.getOrNull() }
                ?.let { dates.format(it.atZone(zone)) }
        }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier =
            Modifier.fillMaxWidth()
                .padding(
                    start = (16 + entry.depth * 20).dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 8.dp,
                ),
    ) {
        Icon(
            imageVector =
                if (entry.isFolder) Icons.Outlined.Folder
                else Icons.AutoMirrored.Outlined.InsertDriveFile,
            contentDescription = null,
            tint = if (entry.isFolder) PlMailTheme.colors.accent else PlMailTheme.colors.inkSoft,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyMedium,
                color = PlMailTheme.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!entry.isFolder) {
                Text(
                    text =
                        listOfNotNull(Formatter.formatShortFileSize(context, entry.size), modified)
                            .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkSoft,
                )
            }
        }
        if (entry.encrypted) {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = stringResource(R.string.archive_encrypted),
                tint = PlMailTheme.colors.inkSoft,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun Message(text: String) {
    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = PlMailTheme.colors.inkSoft,
        )
    }
}

/**
 * The server's name for this language: `de`, `ja`, and the two it keeps apart by country, `pt_BR`
 * and `zh_CN`. One it does not know, it ignores for the person's own.
 */
private fun serverLocale(locale: Locale): String =
    when (locale.language) {
        "pt" -> if (locale.country == "PT") "pt_PT" else "pt_BR"
        "zh" -> "zh_CN"
        else -> locale.language
    }

/** Where the server serves the page; a link elsewhere leaves the view. */
private const val PAGE_PATH = "/app-preview/"
