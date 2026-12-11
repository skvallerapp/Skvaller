package io.github.skvallerapp.skvaller

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.skvaller_ffi.ListScope
import uniffi.skvaller_ffi.Font
import uniffi.skvaller_ffi.FontSize
import uniffi.skvaller_ffi.Theme

/** The article's width beside the list on a wide screen. */
private val ARTICLE_PANE = 560.dp

/** The screens, as keys on the back stack. */
data object AccountsKey
data object AddAccountKey
data object SettingsKey
data class AccountKey(val accountId: String)
data class AccountSettingsKey(val accountId: String)
data class ReaderViewKey(val accountId: String)
data class ListKey(val accountId: String, val scope: ListScope, val title: String)
data class ArticleKey(val accountId: String, val articleId: String)

/**
 * The back stack as strings, so it outlives a rotation and the system ending the app in the
 * background. Each key is its fields, separated by a character no ID or title holds.
 */
private val BackStackSaver = Saver<SnapshotStateList<Any>, ArrayList<String>>(
    save = { stack -> ArrayList(stack.map(::encode)) },
    restore = { saved -> mutableStateListOf<Any>().apply { saved.mapNotNullTo(this, ::decode) } },
)

private const val SEP = "\u0000"

private fun encode(key: Any): String = when (key) {
    AccountsKey -> listOf("accounts")
    AddAccountKey -> listOf("add")
    SettingsKey -> listOf("settings")
    is AccountKey -> listOf("account", key.accountId)
    is AccountSettingsKey -> listOf("accountSettings", key.accountId)
    is ReaderViewKey -> listOf("readerView", key.accountId)
    is ListKey -> {
        val (kind, id) = when (val scope = key.scope) {
            ListScope.All -> "all" to ""
            is ListScope.Folder -> "folder" to scope.id
            is ListScope.Feed -> "feed" to scope.id
        }
        listOf("list", key.accountId, kind, id, key.title)
    }
    is ArticleKey -> listOf("article", key.accountId, key.articleId)
    else -> error("No saved form for $key")
}.joinToString(SEP)

private fun decode(saved: String): Any? {
    val f = saved.split(SEP)
    return when (f[0]) {
        "accounts" -> AccountsKey
        "add" -> AddAccountKey
        "settings" -> SettingsKey
        "account" -> AccountKey(f[1])
        "accountSettings" -> AccountSettingsKey(f[1])
        "readerView" -> ReaderViewKey(f[1])
        "list" -> ListKey(
            f[1],
            when (f[2]) {
                "folder" -> ListScope.Folder(f[3])
                "feed" -> ListScope.Feed(f[3])
                else -> ListScope.All
            },
            f[4],
        )
        "article" -> ArticleKey(f[1], f[2])
        else -> null
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val store = store
            // The theme is known before the first screen shows, so it doesn't flash. The
            // app failing to open shows on the screens, in the System theme. Loaded once a
            // process: a later load could undo a choice not yet saved.
            var ready by remember { mutableStateOf(store.settings != null) }
            LaunchedEffect(Unit) {
                if (ready) return@LaunchedEffect
                withContext(Dispatchers.IO) { runCatching { store.loadSettings() } }
                ready = true
            }
            val settings = store.settings
            val theme = settings?.theme ?: Theme.SYSTEM
            // The status and navigation bars' icons as dark or light as the theme.
            val dark = isDark(theme)
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    // As enableEdgeToEdge's own default, a scrim behind three-button navigation.
                    SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                )
            }
            SkvallerTheme(theme, settings?.uiFont ?: Font.INTER, settings?.fontSize ?: FontSize.M) {
                if (ready) App() else Box(Modifier.fillMaxSize().background(colors.list))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The system's language, clock or region may have changed while the app was away.
        (application as SkvallerApplication).store.useSettings()
    }

    private companion object {
        val LIGHT_SCRIM = Color.argb(0xe6, 0xff, 0xff, 0xff)
        val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}

/**
 * A stack of screens, as Reeder's: accounts, an account's folders and feeds, a list of
 * articles, an article. Back, the system's gesture too, goes up one. On a wide screen the
 * last three are panes side by side, as many as fit.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun App() {
    val backStack = rememberSaveable(saver = BackStackSaver) { mutableStateListOf<Any>(AccountsKey) }
    // The app is open: the background sync starts, the sync on start among them. Not
    // in the background work's process, which syncs only what is due.
    val store = store
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { store.skvaller.startSync() } }
    // At launch, one account opens at once, and none opens the sign-in.
    val accounts by load { it.accounts() }
    var placed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(accounts) {
        val list = accounts?.getOrNull() ?: return@LaunchedEffect
        if (placed) return@LaunchedEffect
        placed = true
        when (list.size) {
            0 -> backStack.add(AddAccountKey)
            1 -> backStack.add(AccountKey(list[0].id))
        }
    }
    // A list opened beside the one shown, or an article beside the one shown, takes its
    // place rather than going on top: a pane shows one at a time.
    val push: (Any) -> Unit = { key ->
        val replaces: (Any) -> Boolean = when (key) {
            is ListKey -> { it -> it is ListKey || it is ArticleKey }
            is ArticleKey -> { it -> it is ArticleKey }
            else -> { _ -> false }
        }
        while (backStack.size > 1 && replaces(backStack.last())) backStack.removeAt(backStack.lastIndex)
        backStack.add(key)
    }
    val back: () -> Unit = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }
    // Clear of the navigation bar and a cutout at the sides, as in landscape; the screens
    // pad the top and bottom themselves.
    Box(
        Modifier
            .fillMaxSize()
            .background(colors.list)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        NavDisplay(
            backStack = backStack,
            onBack = back,
            // A covered screen keeps its scroll position and what it holds.
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            sceneStrategies = listOf(rememberListDetailSceneStrategy()),
            entryProvider = { key ->
                val pane = when (key) {
                    is AccountKey -> ListDetailSceneStrategy.listPane(detailPlaceholder = {
                        Box(Modifier.fillMaxSize().background(colors.list))
                    })
                    is ListKey -> ListDetailSceneStrategy.detailPane()
                    // Beside the list, the article has the larger share.
                    is ArticleKey -> ListDetailSceneStrategy.extraPane() +
                        ListDetailSceneStrategy.preferredPaneSize(ARTICLE_PANE, Dp.Unspecified)
                    else -> emptyMap()
                }
                NavEntry(key, metadata = pane) {
                    when (key) {
                        is AccountsKey -> AccountsScreen(push)
                        is SettingsKey -> SettingsScreen(back)
                        is AddAccountKey -> AddAccountScreen(onBack = back, onAdded = { id ->
                            back()
                            push(AccountKey(id))
                        })
                        is AccountKey -> AccountScreen(key.accountId, push, back, onUnsubscribed = { feedId ->
                            // The feed's list, open beside the account, closes with what is on it.
                            val at = backStack.indexOfFirst {
                                it is ListKey && it.accountId == key.accountId && (it.scope as? ListScope.Feed)?.id == feedId
                            }
                            if (at > 0) while (backStack.size > at) backStack.removeAt(backStack.lastIndex)
                        })
                        is AccountSettingsKey -> AccountSettingsScreen(key.accountId, push, back, onRemoved = {
                            while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                        })
                        is ReaderViewKey -> ReaderViewSettingsScreen(key.accountId, back)
                        is ListKey -> ArticleListScreen(key, push, back)
                        is ArticleKey -> ReaderScreen(key, back)
                        else -> error("No screen for $key")
                    }
                }
            },
        )
    }
}
