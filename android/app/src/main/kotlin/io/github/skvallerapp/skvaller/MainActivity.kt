package io.github.skvallerapp.skvaller

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import uniffi.skvaller_ffi.ListScope

/** The screens, as keys on the back stack. */
data object AccountsKey
data object AddAccountKey
data class AccountKey(val accountId: String)
data class ListKey(val accountId: String, val scope: ListScope, val title: String)
data class ArticleKey(val accountId: String, val articleId: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { SkvallerTheme { App() } }
    }
}

/**
 * A stack of screens, as Reeder's: accounts, an account's folders and feeds, a list of
 * articles, an article. Back, the system's gesture too, goes up one.
 */
@Composable
private fun App() {
    val backStack = remember { mutableStateListOf<Any>(AccountsKey) }
    // At launch, one account opens at once, and none opens the sign-in.
    val accounts by load { it.accounts() }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(accounts) {
        val list = accounts?.getOrNull() ?: return@LaunchedEffect
        if (placed) return@LaunchedEffect
        placed = true
        when (list.size) {
            0 -> backStack.add(AddAccountKey)
            1 -> backStack.add(AccountKey(list[0].id))
        }
    }
    val push: (Any) -> Unit = { backStack.add(it) }
    val back: () -> Unit = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }
    Box(Modifier.fillMaxSize().background(colors.list)) {
        NavDisplay(
            backStack = backStack,
            onBack = back,
            // A covered screen keeps its scroll position and what it holds.
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            entryProvider = { key ->
                NavEntry(key) {
                    when (key) {
                        is AccountsKey -> AccountsScreen(push)
                        is AddAccountKey -> AddAccountScreen(onBack = back, onAdded = { id ->
                            back()
                            push(AccountKey(id))
                        })
                        is AccountKey -> AccountScreen(key.accountId, push, back)
                        is ListKey -> ArticleListScreen(key, push, back)
                        is ArticleKey -> ReaderScreen(key, back)
                        else -> error("No screen for $key")
                    }
                }
            },
        )
    }
}
