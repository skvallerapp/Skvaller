package io.github.skvallerapp.skvaller

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.skvaller_ffi.AccountRow
import uniffi.skvaller_ffi.ArticleRow
import uniffi.skvaller_ffi.ChangeListener
import uniffi.skvaller_ffi.Filter

/**
 * The spike: the first account's articles under day headers, a feed to add and a sync,
 * to prove the Rust core, its cache and its TLS on Android. Not the app's design.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as SkvallerApplication
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Spike(app) }
            }
        }
    }
}

private data class Day(val date: LocalDate, val articles: List<ArticleRow>)

private val zone: ZoneId = ZoneId.systemDefault()
private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)

private fun ArticleRow.date(): LocalDate = Instant.ofEpochMilli(published).atZone(zone).toLocalDate()

@Composable
private fun Spike(app: SkvallerApplication) {
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf<AccountRow?>(null) }
    var days by remember { mutableStateOf<List<Day>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reloads by remember { mutableIntStateOf(0) }
    var url by remember { mutableStateOf("https://blog.rust-lang.org/feed.xml") }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            app.skvaller.watch(object : ChangeListener {
                override fun onChange(accountId: String?) {
                    scope.launch { reloads++ }
                }
            })
        }
    }

    LaunchedEffect(reloads) {
        runCatching {
            withContext(Dispatchers.IO) {
                val s = app.skvaller
                val first = s.accounts().firstOrNull()
                val articles = first?.let { s.articles(it.id, Filter.ALL) }.orEmpty()
                first to articles.groupBy { it.date() }.map { (date, list) -> Day(date, list) }
            }
        }.onSuccess { (first, grouped) ->
            account = first
            days = grouped
        }.onFailure { message = it.message }
    }

    fun run(action: suspend () -> Unit) {
        scope.launch {
            busy = true
            runCatching { withContext(Dispatchers.IO) { action() } }
                .onFailure { message = it.message }
            busy = false
            reloads++
        }
    }

    Column(Modifier.safeDrawingPadding()) {
        Text(
            text = account?.let { "${it.name} · ${it.unread} unread" } ?: "No account",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(16.dp),
        )
        Row(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(url, { url = it }, Modifier.weight(1f), singleLine = true)
            Button(enabled = !busy && account != null, onClick = {
                val id = account!!.id
                run { app.skvaller.addFeed(id, url) }
            }) { Text("Add") }
            Button(enabled = !busy && account != null, onClick = {
                val id = account!!.id
                run { app.skvaller.syncNow(id) }
            }) { Text("Sync") }
        }
        (message ?: account?.error)?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        }
        ArticleList(days) { article ->
            val id = account!!.id
            run { app.skvaller.setRead(id, listOf(article.id), !article.read) }
        }
    }
}

@Composable
private fun ArticleList(days: List<Day>, onTap: (ArticleRow) -> Unit) {
    val today = LocalDate.now(zone)
    LazyColumn(Modifier.fillMaxSize()) {
        for (day in days) {
            stickyHeader(key = day.date.toEpochDay()) {
                Text(
                    text = when (day.date) {
                        today -> "Today"
                        today.minusDays(1) -> "Yesterday"
                        else -> day.date.format(dateFormat)
                    }.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            items(day.articles, key = { it.id }) { ArticleItem(it, onTap) }
        }
    }
}

@Composable
private fun ArticleItem(article: ArticleRow, onTap: (ArticleRow) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { onTap(article) }
            .alpha(if (article.read) 0.5f else 1f)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row {
            Text(
                article.feedTitle,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                Instant.ofEpochMilli(article.published).atZone(zone).format(timeFormat),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Text(
            article.title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
