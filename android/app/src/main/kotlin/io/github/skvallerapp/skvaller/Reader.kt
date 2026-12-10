package io.github.skvallerapp.skvaller

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.skvaller_ffi.ArticleView
import uniffi.skvaller_ffi.Skvaller

/**
 * The article in a WebView, in the desktop's reader style (frame.css). Opening it marks it
 * read. Its HTML is untrusted: scripts are off, it can't read files, every request it
 * makes is loaded through the app's guarded client ([Skvaller.fetch]), and its links open
 * in a Custom Tab rather than in the reader.
 */
@Composable
fun ReaderScreen(key: ArticleKey, back: () -> Unit) {
    val store = store
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val article by load(key) { it.article(key.accountId, key.articleId) }
    LaunchedEffect(key) {
        withContext(Dispatchers.IO) { runCatching { store.skvaller.setRead(key.accountId, listOf(key.articleId), true) } }
    }

    fun act(action: (Skvaller) -> Unit) {
        scope.launch { withContext(Dispatchers.IO) { runCatching { action(store.skvaller) } } }
    }

    val shown = article?.getOrNull()
    Column(Modifier.fillMaxSize().background(colors.list)) {
        // Beside the list, the list's pane has the back button.
        TopBar("", onBack = back.takeIf { leftmost(ListDetailPaneScaffoldRole.Extra) }, sides = 144.dp) {
            if (shown != null) {
                IconButton(onClick = { act { it.setRead(key.accountId, listOf(shown.id), !shown.read) } }) {
                    Icon(
                        if (shown.read) Icons.Circle else Icons.Dot,
                        contentDescription = I18n.t(if (shown.read) "reader.markUnread" else "reader.markRead"),
                        tint = colors.text2,
                    )
                }
                IconButton(onClick = { act { it.setStarred(key.accountId, listOf(shown.id), !shown.starred) } }) {
                    Icon(
                        if (shown.starred) Icons.StarFilled else Icons.Star,
                        contentDescription = I18n.t(if (shown.starred) "reader.unstar" else "reader.addStar"),
                        tint = if (shown.starred) colors.star else colors.text2,
                    )
                }
                IconButton(onClick = { openLink(context, shown.url) }) {
                    Icon(Icons.Open, contentDescription = I18n.t("reader.openInBrowser"), tint = colors.text2)
                }
            }
        }
        when {
            article?.exceptionOrNull() != null -> Message(article?.exceptionOrNull()?.message.orEmpty(), colors.error)
            shown != null -> ArticleWebView(shown, store.skvaller, Modifier.weight(1f).navigationBarsPadding())
            article?.getOrNull() == null && article != null -> Message(I18n.t("reader.empty"))
        }
    }
}

/** Opens [url] in a Custom Tab, over the app. */
private fun openLink(context: Context, url: String) {
    val uri = Uri.parse(url)
    if (uri.scheme == "http" || uri.scheme == "https" || uri.scheme == "mailto") {
        runCatching { CustomTabsIntent.Builder().build().launchUrl(context, uri) }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ArticleWebView(article: ArticleView, skvaller: Skvaller, modifier: Modifier) {
    val context = LocalContext.current
    val background = colors.list.toArgb()
    val document = remember(article.id, article.html) { document(context, article) }
    AndroidView(
        modifier = modifier,
        factory = {
            WebView(it).apply {
                setBackgroundColor(background)
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.setGeolocationEnabled(false)
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val url = request.url.toString()
                        if (url.startsWith("data:")) return null
                        // The document itself, loaded from a string.
                        if (url == BASE) return null
                        val fetched = skvaller.fetch(url)
                            ?: return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                        val type = fetched.contentType.orEmpty()
                        return WebResourceResponse(
                            type.substringBefore(';').trim().ifEmpty { "application/octet-stream" },
                            type.substringAfter("charset=", "").trim().ifEmpty { null },
                            ByteArrayInputStream(fetched.body),
                        )
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        openLink(view.context, request.url.toString())
                        return true
                    }
                }
            }
        },
        update = { view ->
            if (view.tag != article.id) {
                view.tag = article.id
                view.loadDataWithBaseURL(BASE, document, "text/html", "utf-8", null)
            }
        },
    )
}

/** Where the document says it comes from: nowhere real, so nothing resolves against it. */
private const val BASE = "about:blank"

private var frameCss: String? = null

/** The reader's document, as the desktop's `article::document` makes it, sized for a phone. */
private fun document(context: Context, article: ArticleView): String {
    val css = frameCss ?: context.assets.open("frame.css").bufferedReader().use { it.readText() }.also { frameCss = it }
    val date = Instant.ofEpochMilli(article.published).atZone(zone)
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.LONG, FormatStyle.SHORT))
    val author = article.author.trim()
    val byline = listOfNotNull(
        author.takeIf { it.isNotEmpty() && !it.equals(article.feedTitle.trim(), ignoreCase = true) }?.let(::escape),
        escape(article.feedTitle),
    ).joinToString("<br>")
    val vars = "--article-font: system-ui, sans-serif; --headline-font: system-ui, sans-serif; " +
        "--line-width: 38em; --article-scale: 1; --article-meta-scale: 1"
    return "<!doctype html><html data-theme=\"system\" data-motion=\"on\" style=\"$vars\"><head>" +
        "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
        "<style>$css\nbody { padding: 20px 18px 48px; }\nh1 { font-size: 26px; }</style></head>" +
        "<body><article><header><div class=\"date\">${escape(date)}</div>" +
        "<h1><a href=\"${escape(article.url)}\">${escape(article.title)}</a></h1>" +
        "<div class=\"source\">$byline</div></header>${article.html}</article></body></html>"
}

private fun escape(text: String): String = text
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
