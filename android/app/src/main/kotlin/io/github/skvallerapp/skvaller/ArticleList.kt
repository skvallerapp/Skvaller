package io.github.skvallerapp.skvaller

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import uniffi.skvaller_ffi.ThumbnailSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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

/** The rows a list has shown, and those its search has, kept while the list is on the back stack. */
class Kept : ViewModel() {
    val list = Shown()
    val search = Shown()
}

/** The rows shown of one list or search. */
class Shown {
    private var of: Any? = null

    /** Read off the main thread by the loader, so a concurrent set. */
    private val ids: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The rows shown of [what]: none yet when it changed. */
    fun of(what: Any): MutableSet<String> {
        if (of != what) {
            of = what
            ids.clear()
        }
        return ids
    }
}

/**
 * The rows under day headers, and [kept], the set they go into once shown. [searched]:
 * a search's results, not the list's rows.
 */
private class Loaded(
    val days: List<Day>,
    val icons: Map<String, String?>,
    val kept: MutableSet<String>,
    val searched: Boolean,
) {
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
    // The search over the list, while its field is open, as the desktop's.
    var searching by rememberSaveable(key) { mutableStateOf(false) }
    var query by rememberSaveable(key) { mutableStateOf("") }
    // Every feed rather than the list's.
    var everywhere by rememberSaveable(key) { mutableStateOf(false) }
    // Opened by its button, not come back to: the field takes the focus once.
    var focusSearch by rememberSaveable(key) { mutableStateOf(false) }
    val search = query.trim().takeIf { searching && it.isNotEmpty() }
    val kept = viewModel<Kept>()
    // Results are not the list's rows: closing the search, it shows as it would have.
    val shown = kept.list.of(filter)
    val found = kept.search.of(listOf(filter, search, everywhere))
    val loaded by load(key, filter, search, everywhere) { s ->
        if (search != null) {
            val scope = if (everywhere) ListScope.All else key.scope
            loaded(s, key, sticky(filter, found) { s.search(key.accountId, it, scope, search) }, found, searched = true)
        } else {
            loaded(s, key, sticky(filter, shown) { s.articles(key.accountId, it, key.scope) }, shown, searched = false)
        }
    }
    LaunchedEffect(loaded) { loaded?.getOrNull()?.let { l -> l.articles.forEach { l.kept.add(it.id) } } }
    // The list keeps its place under the search; each search starts at the top.
    val listState = rememberLazyListState()
    val searchState = rememberSaveable(search, everywhere, saver = LazyListState.Saver) { LazyListState() }

    fun closeSearch() {
        searching = false
        query = ""
        everywhere = false
    }

    BackHandler(searching) { closeSearch() }
    var refreshing by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }

    fun act(action: (Skvaller) -> Unit) {
        scope.launch { withContext(Dispatchers.IO) { runCatching { action(store.skvaller) } } }
    }

    val unread = loaded?.getOrNull()?.articles?.filter { !it.read }.orEmpty()

    fun markAll() {
        val ids = unread.map { it.id }
        // Unread empties of the rows it kept, as the desktop's does: those of the
        // search, while searching.
        loaded?.getOrNull()?.kept?.clear()
        act { it.markAllRead(key.accountId, ids) }
    }

    // Beside the account, the account's pane has the back button and the filters.
    val first = leftmost(ListDetailPaneScaffoldRole.Detail)
    // Above the search's keyboard.
    Column(Modifier.fillMaxSize().background(colors.list).imePadding()) {
        // All of them named in the filter and the language shown now, not as opened.
        if (searching) {
            SearchBar(
                query,
                onQuery = { query = it },
                everywhere = everywhere.takeIf { key.scope !is ListScope.All },
                onEverywhere = { everywhere = it },
                onClose = ::closeSearch,
                focus = focusSearch,
                onFocused = { focusSearch = false },
            )
        } else {
            TopBar(if (key.scope is ListScope.All) allTitle(filter) else key.title, onBack = back.takeIf { first }) {
                IconButton(onClick = {
                    searching = true
                    focusSearch = true
                }) {
                    Icon(Icons.Search, contentDescription = I18n.t("list.search"), tint = colors.text2)
                }
            }
        }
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
            // By what is shown, which lags the search a moment: the list's place is kept
            // from being measured against results.
            LazyColumn(Modifier.fillMaxSize(), state = if (list?.searched == true) searchState else listState) {
                if (list != null && list.days.isEmpty()) {
                    item { Message(if (list.searched) I18n.t("list.noMatches") else emptyText(filter)) }
                }
                loaded?.exceptionOrNull()?.let { item { Message(it.message.orEmpty(), colors.error) } }
                for (day in list?.days.orEmpty()) {
                    stickyHeader(key = "day:${day.date}") { DayHeader(day.date) }
                    items(day.articles, key = { it.id }) { article ->
                        ArticleItem(
                            key.accountId,
                            article,
                            icon = list?.icons?.get(article.feedId),
                            thumbnails = store.settings?.thumbnailSize ?: ThumbnailSize.MEDIUM,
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

/** The [rows] in [filter], and those [shown] before that have left it since. */
private fun sticky(filter: Filter, shown: Set<String>, rows: (Filter) -> List<ArticleRow>): List<ArticleRow> =
    if (filter == Filter.ALL || shown.isEmpty()) {
        rows(filter)
    } else {
        rows(Filter.ALL).filter { it.id in shown || (if (filter == Filter.UNREAD) !it.read else it.starred) }
    }

/** [rows] under day headers, with their feeds' icons, to go into [kept] once shown. */
private fun loaded(s: Skvaller, key: ListKey, rows: List<ArticleRow>, kept: MutableSet<String>, searched: Boolean): Loaded {
    val icons = s.library(key.accountId, Filter.ALL).let { lib ->
        (lib.feeds + lib.folders.flatMap { it.feeds }).associate { it.id to it.icon }
    }
    val days = rows.groupBy { Dates.date(it.published) }.map { (date, articles) -> Day(date, articles) }
    return Loaded(days, icons, kept, searched)
}

/**
 * The search field in place of the title bar, focused when [focus], with All Feeds when
 * [everywhere] is a choice, and closing it.
 */
@Composable
private fun SearchBar(
    query: String,
    onQuery: (String) -> Unit,
    everywhere: Boolean?,
    onEverywhere: (Boolean) -> Unit,
    onClose: () -> Unit,
    focus: Boolean,
    onFocused: () -> Unit,
) {
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focus) {
        if (focus) {
            requester.requestFocus()
            onFocused()
        }
    }
    Row(
        Modifier
            .background(colors.sidebar)
            .statusBarsPadding()
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(start = 16.dp, end = 4.dp)
            .semantics { isTraversalGroup = true },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SmallIcon(Icons.Search)
        BasicTextField(
            query,
            onQuery,
            Modifier
                .weight(1f)
                .padding(start = 10.dp)
                .focusRequester(requester),
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(color = colors.text, fontSize = 17.sp),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text(I18n.t("list.search"), color = colors.text3, fontSize = 17.sp)
                    field()
                }
            },
        )
        if (everywhere != null) {
            FilterChip(
                selected = everywhere,
                onClick = { onEverywhere(!everywhere) },
                label = {
                    Text(
                        I18n.t("list.searchEverywhere"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                // The field keeps room at a large font size.
                modifier = Modifier.padding(start = 8.dp).widthIn(max = 140.dp),
                // As the desktop's: a pressed button's background once chosen, no border.
                shape = RoundedCornerShape(6.dp),
                border = null,
                colors = FilterChipDefaults.filterChipColors(
                    labelColor = colors.text2,
                    selectedContainerColor = colors.pressed,
                    selectedLabelColor = colors.text,
                ),
            )
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Close, contentDescription = I18n.t("list.closeSearch"), tint = colors.text2)
        }
    }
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
    thumbnails: ThumbnailSize,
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
        // A thumbnail beside the text, or a Large one under the headline, as the desktop's.
        val shows = article.thumbnail && thumbnails != ThumbnailSize.NONE
        Row(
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
        ) {
            if (shows && thumbnails != ThumbnailSize.LARGE) {
                val side = if (thumbnails == ThumbnailSize.SMALL) 40.dp else 64.dp
                Thumbnail(accountId, article.id, Modifier.padding(top = 2.dp, end = 12.dp).size(side))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                if (shows && thumbnails == ThumbnailSize.LARGE) {
                    Thumbnail(accountId, article.id, Modifier.padding(vertical = 6.dp).fillMaxWidth().aspectRatio(16f / 9f))
                }
                Preview(accountId, article.id)
            }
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

/**
 * The article's thumbnail, filling [modifier]'s box from the middle, loaded as the row
 * comes into view. The box holds its place while it loads.
 */
@Composable
private fun Thumbnail(accountId: String, articleId: String, modifier: Modifier) {
    val store = store
    val shape = RoundedCornerShape(6.dp)
    // Decoded for the box's size in pixels.
    BoxWithConstraints(modifier.clip(shape).border(1.dp, colors.separator, shape)) {
        val (width, height) = constraints.maxWidth to constraints.maxHeight
        var bitmap by remember(accountId, articleId, width, height) {
            mutableStateOf(store.cachedThumbnail(accountId, articleId, width, height))
        }
        LaunchedEffect(accountId, articleId, width, height) {
            if (bitmap == null) bitmap = withContext(Dispatchers.IO) { store.thumbnail(accountId, articleId, width, height) }
        }
        bitmap?.let { Image(it, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
    }
}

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
