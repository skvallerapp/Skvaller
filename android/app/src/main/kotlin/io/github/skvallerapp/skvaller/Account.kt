package io.github.skvallerapp.skvaller

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.skvaller_ffi.FeedFolder
import uniffi.skvaller_ffi.FeedRow
import uniffi.skvaller_ffi.Filter
import uniffi.skvaller_ffi.FolderRow
import uniffi.skvaller_ffi.ListScope
import uniffi.skvaller_ffi.SkvallerException

/** An account's folders and feeds in the filter, under a row for all of them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(accountId: String, push: (Any) -> Unit, back: () -> Unit, onUnsubscribed: (String) -> Unit) {
    val store = store
    val filter = store.filter
    val scope = rememberCoroutineScope()
    val account by load(accountId) { s -> s.accounts().find { it.id == accountId } }
    val library by load(accountId, filter) { it.library(accountId, filter) }
    var refreshing by remember { mutableStateOf(false) }
    // Only the local account keeps its own feeds; a sync account's are managed on its server.
    val local = account?.getOrNull()?.local == true
    var adding by rememberSaveable { mutableStateOf(false) }
    var leaving by remember { mutableStateOf<FeedRow?>(null) }

    fun open(scope: ListScope, title: String) = push(ListKey(accountId, scope, title))

    // Its server rejected the token: the form to sign in again in its place, as on the
    // desktop. Signing in clears the rejection, and the account shows again.
    account?.getOrNull()?.takeIf { it.unauthorized && it.server != null }?.let {
        SignInAgain(it, back = back)
        return
    }

    Column(Modifier.fillMaxSize().background(colors.sidebar)) {
        TopBar(account?.getOrNull()?.name.orEmpty(), onBack = back) {
            if (local) {
                IconButton(onClick = { adding = true }) {
                    Icon(Icons.Plus, contentDescription = I18n.t("addFeed.title"), tint = colors.text2)
                }
            }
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
                        val icon = when (filter) {
                            Filter.UNREAD -> Icons.Dot
                            Filter.STARRED -> Icons.Star
                            Filter.ALL -> Icons.All
                        }
                        val title = allTitle(filter)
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
                            FeedItem(feed, 24, if (local) ({ leaving = feed }) else null) { open(ListScope.Feed(feed.id), feed.title) }
                        }
                    }
                    items(lib.feeds, key = { "feed:${it.id}" }) { feed ->
                        FeedItem(feed, 0, if (local) ({ leaving = feed }) else null) { open(ListScope.Feed(feed.id), feed.title) }
                    }
                }
            }
        }
        BottomBar()
    }

    if (adding) {
        AddFeedDialog(accountId, onDismiss = { adding = false }) { id, title ->
            adding = false
            open(ListScope.Feed(id), title)
        }
    }
    leaving?.let { feed ->
        AlertDialog(
            onDismissRequest = { leaving = null },
            title = { Text(I18n.t("sidebar.unsubscribeTitle", "feed" to feed.title)) },
            text = { Text(I18n.t("sidebar.unsubscribeMessage")) },
            confirmButton = {
                TextButton(onClick = {
                    leaving = null
                    onUnsubscribed(feed.id)
                    store.change { it.unsubscribe(accountId, feed.id) }
                }) { Text(I18n.t("sidebar.unsubscribeConfirm"), color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { leaving = null }) { Text(I18n.t("common.cancel")) } },
        )
    }
}

/**
 * A feed's row. With [onUnsubscribe], a long press opens its menu, as the desktop's
 * sidebar's context menu; a screen reader names the long press for it.
 */
@Composable
private fun FeedItem(feed: FeedRow, indent: Int, onUnsubscribe: (() -> Unit)?, onClick: () -> Unit) {
    val bitmap = store.icon(feed.icon)
    var menu by remember { mutableStateOf(false) }
    val unsubscribe = I18n.t("sidebar.unsubscribe")
    Box {
        LibraryItem(
            feed.title,
            feed.count,
            indent = indent,
            onClick = onClick,
            // The long press's haptic is combinedClickable's own.
            onLongClick = onUnsubscribe?.let { { menu = true } },
            onLongClickLabel = unsubscribe,
            leading = {
                if (bitmap != null) {
                    Image(bitmap, contentDescription = null, modifier = Modifier.size(18.dp))
                } else {
                    SmallIcon(Icons.Feed)
                }
            },
        )
        if (onUnsubscribe != null) {
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(unsubscribe) },
                    onClick = {
                        menu = false
                        onUnsubscribe()
                    },
                )
            }
        }
    }
}

/**
 * The desktop's add-feed form: an address, of a feed or a web page that links to one, and
 * a folder, or a new one by name. Waits for the feed to be fetched, then calls [onAdded] with its ID and title.
 */
@Composable
private fun AddFeedDialog(accountId: String, onDismiss: () -> Unit, onAdded: (String, String) -> Unit) {
    val store = store
    val scope = rememberCoroutineScope()
    val folders by load(accountId) { it.library(accountId, Filter.ALL).folders }
    var url by rememberSaveable { mutableStateOf("") }
    // By ID, to survive a rotation; one gone meanwhile is None.
    var folderId by rememberSaveable { mutableStateOf<String?>(null) }
    val choices = folders?.getOrNull().orEmpty()
    val folder = choices.find { it.id == folderId }
    // "New Folder…" chosen, and the folder's name.
    var making by rememberSaveable { mutableStateOf(false) }
    var newTitle by rememberSaveable { mutableStateOf("") }
    // Not before the folders load: a chosen one would go unseen, and the feed into none.
    val ready = folders != null && url.isNotBlank() && (!making || newTitle.isNotBlank())
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val newFocus = remember { FocusRequester() }

    fun add() {
        if (busy || !ready) return
        val address = url.trim()
        val into = when {
            making -> FeedFolder.New(newTitle.trim())
            else -> folder?.let { FeedFolder.Existing(it.id) } ?: FeedFolder.None
        }
        scope.launch {
            busy = true
            error = null
            runCatching {
                withContext(Dispatchers.IO) {
                    val id = store.skvaller.addFeed(accountId, address, into)
                    val lib = store.skvaller.library(accountId, Filter.ALL)
                    val title = (lib.feeds + lib.folders.flatMap { it.feeds }).find { it.id == id }?.title
                    id to (title ?: address)
                }
            }
                .onSuccess { (id, title) -> onAdded(id, title) }
                .onFailure {
                    if (it is CancellationException) throw it
                    error = addError(it)
                }
            busy = false
        }
    }

    AlertDialog(
        // Not while adding: the feed is still added, and the error would go unseen.
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(I18n.t("addFeed.title")) },
        text = {
            // Scrolls, to reach the folder's name over the keyboard in landscape.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // The address is typed first: its field takes the focus, and the keyboard
                // opens. Here, in the dialog's own window, where the field is.
                LaunchedEffect(Unit) { if (!making) focus.requestFocus() }
                OutlinedTextField(
                    url, { url = it; error = null },
                    Modifier.fillMaxWidth().focusRequester(focus).semantics { error?.let { error(it) } },
                    label = { Text(I18n.t("addFeed.address")) },
                    placeholder = { Text("example.com/feed.xml") },
                    singleLine = true,
                    enabled = !busy,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    // On to the new folder's name, when there is one to give.
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = if (making) ImeAction.Next else ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { add() }, onNext = { newFocus.requestFocus() }),
                )
                run {
                    var expanded by remember { mutableStateOf(false) }
                    // A field that opens the folders' menu: the field is read-only, takes no
                    // focus and is hidden from a screen reader; a click on it goes to the
                    // box laid over it.
                    val chosen = when {
                        making -> I18n.t("addFeed.newFolderOption")
                        else -> folder?.title ?: I18n.t("addFeed.noFolder")
                    }
                    Box(Modifier.padding(top = 8.dp)) {
                        OutlinedTextField(
                            chosen, {},
                            Modifier.fillMaxWidth().focusProperties { canFocus = false }.clearAndSetSemantics {},
                            readOnly = true,
                            enabled = !busy,
                            singleLine = true,
                            label = { Text(I18n.t("addFeed.folder")) },
                            trailingIcon = { SmallIcon(Icons.UpDown) },
                        )
                        Box(
                            Modifier
                                .matchParentSize()
                                .clickable(enabled = !busy, role = Role.DropdownList) { expanded = true }
                                .semantics { contentDescription = "${I18n.t("addFeed.folder")}: $chosen" },
                        )
                        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                            for (choice in listOf<FolderRow?>(null) + choices) {
                                DropdownMenuItem(
                                    text = { Text(choice?.title ?: I18n.t("addFeed.noFolder")) },
                                    onClick = {
                                        folderId = choice?.id
                                        making = false
                                        expanded = false
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(I18n.t("addFeed.newFolderOption")) },
                                onClick = {
                                    making = true
                                    expanded = false
                                },
                            )
                        }
                    }
                }
                if (making) {
                    LaunchedEffect(Unit) { newFocus.requestFocus() }
                    OutlinedTextField(
                        newTitle, { newTitle = it; error = null },
                        Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(newFocus),
                        label = { Text(I18n.t("addFeed.newFolder")) },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { add() }),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::add, enabled = !busy && ready) {
                Text(I18n.t(if (busy) "common.adding" else "addFeed.add"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(I18n.t("common.cancel")) } },
    )
}

/** Why adding a feed failed, as the desktop words it. */
private fun addError(e: Throwable): String = when (e) {
    is SkvallerException.NoFeed -> I18n.t("addFeed.noFeed")
    is SkvallerException.BadUrl -> I18n.t("addFeed.badUrl")
    is SkvallerException.Network -> I18n.t("addFeed.network")
    else -> I18n.sentence(e.message.orEmpty())
}

@Composable
private fun LibraryItem(
    title: String,
    count: Long,
    icon: ImageVector? = null,
    indent: Int = 0,
    bold: Boolean = false,
    leading: @Composable () -> Unit = { icon?.let { SmallIcon(it) } },
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .combinedClickable(onLongClick = onLongClick, onLongClickLabel = onLongClickLabel, onClick = onClick)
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
