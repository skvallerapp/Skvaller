package io.github.skvallerapp.skvaller

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.skvaller_ffi.ArticleRow
import uniffi.skvaller_ffi.Filter
import uniffi.skvaller_ffi.ListScope
import uniffi.skvaller_ffi.Skvaller

private class Day(val date: LocalDate, val articles: List<ArticleRow>)

/** The rows a list has shown in its filter, kept while the list is on the back stack. */
class Kept : ViewModel() {
    private var filter: Filter? = null

    /** Read off the main thread by the loader, so a concurrent set. */
    private val ids: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The rows shown in [filter]: none yet when the filter changed. */
    fun ids(filter: Filter): MutableSet<String> {
        if (this.filter != filter) {
            this.filter = filter
            ids.clear()
        }
        return ids
    }
}

private class Loaded(val days: List<Day>, val icons: Map<String, String?>) {
    val articles: List<ArticleRow> get() = days.flatMap { it.articles }
}

/**
 * A list's articles under day headers, newest first. A row swiped right is marked read or
 * unread, swiped left starred or unstarred. Rows read or unstarred here stay until the
 * list is left, as the desktop's list keeps them, so a row doesn't vanish under the thumb.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArticleListScreen(key: ListKey, push: (Any) -> Unit, back: () -> Unit) {
    val store = store
    val filter = store.filter
    val scope = rememberCoroutineScope()
    val shown = viewModel<Kept>().ids(filter)
    val loaded by load(key, filter) { s -> loadList(s, key, filter, shown) }
    LaunchedEffect(loaded) { loaded?.getOrNull()?.articles?.forEach { shown.add(it.id) } }
    var refreshing by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }

    fun act(action: (Skvaller) -> Unit) {
        scope.launch { withContext(Dispatchers.IO) { runCatching { action(store.skvaller) } } }
    }

    val unread = loaded?.getOrNull()?.articles?.filter { !it.read }.orEmpty()

    fun markAll() {
        val ids = unread.map { it.id }
        // Unread empties of the rows it kept, as the desktop's does.
        shown.clear()
        act { it.markAllRead(key.accountId, ids) }
    }

    // Beside the account, the account's pane has the back button and the filters.
    val first = leftmost(ListDetailPaneScaffoldRole.Detail)
    Column(Modifier.fillMaxSize().background(colors.list)) {
        // All of them named in the filter and the language shown now, not as opened.
        TopBar(if (key.scope is ListScope.All) allTitle(filter) else key.title, onBack = back.takeIf { first })
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    withContext(Dispatchers.IO) { runCatching { store.skvaller.syncNow(key.accountId) } }
                    refreshing = false
                }
            },
            modifier = Modifier.weight(1f),
        ) {
            val list = loaded?.getOrNull()
            LazyColumn(Modifier.fillMaxSize()) {
                if (list != null && list.days.isEmpty()) item { Message(emptyText(filter)) }
                loaded?.exceptionOrNull()?.let { item { Message(it.message.orEmpty(), colors.error) } }
                for (day in list?.days.orEmpty()) {
                    stickyHeader(key = "day:${day.date}") { DayHeader(day.date) }
                    items(day.articles, key = { it.id }) { article ->
                        ArticleItem(
                            key.accountId,
                            article,
                            icon = list?.icons?.get(article.feedId),
                            onOpen = { push(ArticleKey(key.accountId, article.id)) },
                            onToggleRead = { act { it.setRead(key.accountId, listOf(article.id), !article.read) } },
                            onToggleStar = { act { it.setStarred(key.accountId, listOf(article.id), !article.starred) } },
                        )
                    }
                }
            }
        }
        BottomBar(filters = first, leading = {
            IconButton(onClick = {
                if (store.settings?.confirmMarkAllRead != false) asking = true else markAll()
            }, enabled = unread.isNotEmpty()) {
                Icon(
                    Icons.Check,
                    contentDescription = I18n.t("list.markAll"),
                    tint = if (unread.isNotEmpty()) colors.text2 else colors.separator,
                )
            }
        })
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(I18n.count("list.markAllQuestion", unread.size.toLong())) },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    markAll()
                }) { Text(I18n.t("list.markAll")) }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(I18n.t("common.cancel")) } },
        )
    }
}

/** The list's articles in [filter], and those shown before that have left it since. */
private fun loadList(s: Skvaller, key: ListKey, filter: Filter, shown: Set<String>): Loaded {
    val rows = if (filter == Filter.ALL || shown.isEmpty()) {
        s.articles(key.accountId, filter, key.scope)
    } else {
        s.articles(key.accountId, Filter.ALL, key.scope).filter {
            it.id in shown || (if (filter == Filter.UNREAD) !it.read else it.starred)
        }
    }
    val icons = s.library(key.accountId, Filter.ALL).let { lib ->
        (lib.feeds + lib.folders.flatMap { it.feeds }).associate { it.id to it.icon }
    }
    val days = rows.groupBy { Dates.date(it.published) }.map { (date, articles) -> Day(date, articles) }
    return Loaded(days, icons)
}

@Composable
private fun DayHeader(day: LocalDate) {
    Text(
        Dates.dayName(day).uppercase(),
        color = colors.text3,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.5.sp,
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.sidebar)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun ArticleItem(
    accountId: String,
    article: ArticleRow,
    icon: String?,
    onOpen: () -> Unit,
    onToggleRead: () -> Unit,
    onToggleStar: () -> Unit,
) {
    val readLabel = I18n.t(if (article.read) "reader.markUnread" else "reader.markRead")
    val starLabel = I18n.t(if (article.starred) "reader.unstar" else "reader.addStar")
    SwipeRow(
        onRight = onToggleRead,
        onLeft = onToggleStar,
        background = { right, armed ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(if (!armed) colors.separator else if (right) colors.accent else colors.star)
                    .padding(horizontal = 24.dp),
                contentAlignment = if (right) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(
                    if (!right) Icons.Star else if (article.read) Icons.Dot else Icons.Circle,
                    contentDescription = null,
                    tint = if (armed) colors.list else colors.text3,
                )
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.list)
                .clickable(onClick = onOpen)
                // One item to a screen reader: the title first, then where and when, then
                // its state, without the preview.
                .clearAndSetSemantics {
                    contentDescription = "${article.title}, ${article.feedTitle}, ${Dates.time(article.published)}"
                    stateDescription = listOfNotNull(
                        I18n.t("views.unread.label").takeIf { !article.read },
                        I18n.t("views.starred.label").takeIf { article.starred },
                    ).joinToString(", ")
                    customActions = listOf(
                        CustomAccessibilityAction(readLabel) { onToggleRead(); true },
                        CustomAccessibilityAction(starLabel) { onToggleStar(); true },
                    )
                }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                store.icon(icon)?.let {
                    Image(it, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(14.dp))
                }
                Text(
                    article.feedTitle,
                    color = colors.text3,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (article.starred) {
                    Icon(Icons.StarFilled, contentDescription = null, tint = colors.star, modifier = Modifier.padding(end = 4.dp).size(14.dp))
                }
                Text(Dates.time(article.published), color = colors.text3, fontSize = 13.sp)
            }
            Text(
                article.title,
                color = if (article.read) colors.textRead else colors.text,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = if (article.read) FontWeight.Normal else FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Preview(accountId, article.id)
        }
    }
}

/**
 * A row that slides sideways under the thumb: past [THRESHOLD] it ticks and [background]
 * shows armed, and let go there it calls [onRight] or [onLeft], then springs back.
 */
@Composable
private fun SwipeRow(
    onRight: () -> Unit,
    onLeft: () -> Unit,
    background: @Composable (right: Boolean, armed: Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { THRESHOLD.toPx() }
    var offset by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    val drag = rememberDraggableState { delta ->
        offset += delta
        val now = abs(offset) > threshold
        if (now != armed) {
            armed = now
            if (now) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
    }
    Box(Modifier.fillMaxWidth()) {
        if (offset != 0f) {
            Box(Modifier.matchParentSize()) { background(offset > 0, armed) }
        }
        Box(
            Modifier
                .offset { IntOffset(offset.roundToInt(), 0) }
                .draggable(
                    drag,
                    Orientation.Horizontal,
                    onDragStopped = {
                        if (armed) if (offset > 0) onRight() else onLeft()
                        armed = false
                        animate(offset, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { value, _ ->
                            offset = value
                        }
                    },
                ),
        ) { content() }
    }
}

/** How far a row slides before letting go acts. */
private val THRESHOLD = 88.dp

/** The start of the article's text, loaded as the row comes into view. */
@Composable
private fun Preview(accountId: String, articleId: String) {
    val store = store
    val cacheKey = "$accountId/$articleId"
    var text by remember(cacheKey) { mutableStateOf(store.previews.get(cacheKey)) }
    LaunchedEffect(cacheKey) {
        if (text == null) {
            text = withContext(Dispatchers.IO) {
                runCatching { store.skvaller.preview(accountId, articleId) }.getOrDefault("")
            }.also { store.previews.put(cacheKey, it) }
        }
    }
    // Two lines kept while loading, so the row doesn't grow under the thumb.
    if (text != "") {
        Text(
            text.orEmpty(),
            color = colors.text2,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            maxLines = 2,
            minLines = if (text == null) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
