package io.github.skvallerapp.skvaller

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.skvaller_ffi.FeedRow
import uniffi.skvaller_ffi.Filter
import uniffi.skvaller_ffi.ListScope

/** An account's folders and feeds in the filter, under a row for all of them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(accountId: String, push: (Any) -> Unit, back: () -> Unit) {
    val store = store
    val filter = store.filter
    val scope = rememberCoroutineScope()
    val account by load(accountId) { s -> s.accounts().find { it.id == accountId } }
    val library by load(accountId, filter) { it.library(accountId, filter) }
    var refreshing by remember { mutableStateOf(false) }

    fun open(scope: ListScope, title: String) = push(ListKey(accountId, scope, title))

    Column(Modifier.fillMaxSize().background(colors.sidebar)) {
        TopBar(account?.getOrNull()?.name.orEmpty(), onBack = back) {
            IconButton(onClick = { push(AccountSettingsKey(accountId)) }) {
                Icon(Icons.Settings, contentDescription = I18n.t("settings.label"), tint = colors.text2)
            }
        }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    withContext(Dispatchers.IO) { runCatching { store.skvaller.syncNow(accountId) } }
                    refreshing = false
                }
            },
            modifier = Modifier.weight(1f),
        ) {
            val lib = library?.getOrNull()
            LazyColumn(Modifier.fillMaxSize()) {
                // A failed sync says so above the feeds, as on the accounts screen.
                account?.getOrNull()?.let { a ->
                    val (status, failed) = syncStatus(a)
                    if (failed) {
                        item { Text(status, color = colors.error, fontSize = 13.sp, modifier = Modifier.padding(16.dp, 8.dp)) }
                    }
                }
                if (lib != null) {
                    item {
                        val (icon, title) = when (filter) {
                            Filter.UNREAD -> Icons.Dot to I18n.t("views.unread.all")
                            Filter.STARRED -> Icons.Star to I18n.t("views.starred.all")
                            Filter.ALL -> Icons.All to I18n.t("views.all.all")
                        }
                        LibraryItem(title, lib.total, icon = icon) { open(ListScope.All, title) }
                        Separator(indent = 52)
                    }
                    if (lib.folders.isEmpty() && lib.feeds.isEmpty()) {
                        item { Message(emptyText(filter)) }
                    }
                    for (folder in lib.folders) {
                        item(key = "folder:${folder.id}") {
                            LibraryItem(folder.title, folder.count, icon = Icons.Folder, bold = true) {
                                open(ListScope.Folder(folder.id), folder.title)
                            }
                        }
                        items(folder.feeds, key = { "feed:${folder.id}:${it.id}" }) { feed ->
                            FeedItem(feed, indent = 24) { open(ListScope.Feed(feed.id), feed.title) }
                        }
                    }
                    items(lib.feeds, key = { "feed:${it.id}" }) { feed ->
                        FeedItem(feed, indent = 0) { open(ListScope.Feed(feed.id), feed.title) }
                    }
                }
            }
        }
        BottomBar()
    }
}

@Composable
private fun FeedItem(feed: FeedRow, indent: Int, onClick: () -> Unit) {
    val bitmap = store.icon(feed.icon)
    LibraryItem(feed.title, feed.count, indent = indent, onClick = onClick, leading = {
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = Modifier.size(18.dp))
        } else {
            SmallIcon(Icons.Feed)
        }
    })
}

@Composable
private fun LibraryItem(
    title: String,
    count: Long,
    icon: ImageVector? = null,
    indent: Int = 0,
    bold: Boolean = false,
    leading: @Composable () -> Unit = { icon?.let { SmallIcon(it) } },
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(start = (16 + indent).dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { leading() }
        Text(
            title,
            color = colors.text,
            fontSize = 16.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        Count(count)
    }
}
