package io.github.skvallerapp.skvaller

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.skvaller_ffi.AccountRow

/** Every account, with its unread count and last sync; + adds one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(push: (Any) -> Unit) {
    val store = store
    val scope = rememberCoroutineScope()
    val accounts by load { it.accounts() }
    var refreshing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<AccountRow?>(null) }

    Column(Modifier.fillMaxSize().background(colors.sidebar)) {
        TopBar(I18n.t("accounts.menu"), onBack = null) {
            IconButton(onClick = { push(AddAccountKey) }) {
                Icon(Icons.Plus, contentDescription = I18n.t("addAccount.title"), tint = colors.text2)
            }
        }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    withContext(Dispatchers.IO) {
                        val s = store.skvaller
                        s.accounts().map { a -> async { runCatching { s.syncNow(a.id) } } }.awaitAll()
                    }
                    refreshing = false
                }
            },
            modifier = Modifier.weight(1f),
        ) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(accounts?.getOrNull().orEmpty(), key = { it.id }) { account ->
                    AccountItem(account, onOpen = { push(AccountKey(account.id)) }, onRemove = { removing = account })
                    Separator(indent = 72)
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }

    removing?.let { account ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(I18n.t("settings.removeQuestion", "account" to account.name)) },
            text = { Text(I18n.t(if (account.local) "settings.removeLocal" else "settings.removeSync")) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { store.skvaller.removeAccount(account.id) } }
                        store.bump()
                    }
                }) { Text(I18n.t("settings.remove"), color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(I18n.t("common.cancel")) } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AccountItem(account: AccountRow, onOpen: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onOpen, onLongClick = onRemove)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(colors.separator),
            contentAlignment = Alignment.Center,
        ) {
            if (account.local) {
                SmallIcon(Icons.Feed, tint = colors.text2)
            } else {
                // A picture of the name beside it: nothing to read out.
                Text(
                    account.name.take(1).uppercase(),
                    color = colors.text2,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(account.name, color = colors.text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val (status, failed) = syncStatus(account)
            Text(
                status,
                color = if (failed) colors.error else colors.text3,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Count(account.unread)
        SmallIcon(Icons.Chevron)
    }
}

/** Sign in to a Google Reader API service, or add the account that fetches feeds itself. */
@Composable
fun AddAccountScreen(onBack: () -> Unit, onAdded: (String) -> Unit) {
    val store = store
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun add(action: (uniffi.skvaller_ffi.Skvaller) -> String) {
        scope.launch {
            busy = true
            error = null
            runCatching { withContext(Dispatchers.IO) { action(store.skvaller) } }
                .onSuccess { store.bump(); onAdded(it) }
                .onFailure { error = it.message }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().background(colors.list)) {
        TopBar(I18n.t("addAccount.title"), onBack = onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(I18n.t("addAccount.intro"), color = colors.text2, fontSize = 15.sp)
            OutlinedTextField(
                server, { server = it }, Modifier.fillMaxWidth(),
                label = { Text(I18n.t("signIn.server")) }, singleLine = true,
                placeholder = { Text("https://rss.example.com") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            OutlinedTextField(
                username, { username = it }, Modifier.fillMaxWidth(),
                label = { Text(I18n.t("signIn.username")) }, singleLine = true,
            )
            OutlinedTextField(
                password, { password = it }, Modifier.fillMaxWidth(),
                label = { Text(I18n.t("signIn.password")) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            Text(I18n.t("services.other.help"), color = colors.text3, fontSize = 13.sp)
            error?.let { Text(it, color = colors.error, fontSize = 14.sp) }
            Button(
                onClick = { add { it.signIn(server, username, password) } },
                enabled = !busy && server.isNotBlank() && username.isNotBlank() && password.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(I18n.t(if (busy) "signIn.signingIn" else "signIn.submit")) }
            Text(I18n.t("signIn.tokenOnly"), color = colors.text3, fontSize = 13.sp)
            Spacer(Modifier.height(16.dp))
            Text(I18n.t("addAccount.withoutAccount"), color = colors.text3, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            OutlinedButton(onClick = { add { it.addLocalAccount() } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("${I18n.t("addAccount.local")} · ${I18n.t("addAccount.localDetail")}")
            }
        }
    }
}

/**
 * What the account's sync says, as the desktop's sidebar does, and whether it is a
 * failure: a damaged cache first, then a rejected sign-in (which the desktop shows in a
 * banner instead), a sync running, a failed one, the last one, or none yet.
 */
fun syncStatus(account: AccountRow): Pair<String, Boolean> {
    val error = account.error
    val lastSync = account.lastSync
    return when {
        account.cacheBroken ->
            (if (error != null) "${I18n.t("sidebar.cacheDamaged")}: $error" else I18n.t("sidebar.cacheDamaged")) to true
        account.unauthorized -> I18n.t("app.signInAgain", "account" to account.name) to true
        account.syncing -> I18n.t("sidebar.syncing") to false
        error != null -> "${I18n.t("sidebar.syncFailed")}: $error" to true
        lastSync != null -> moment(lastSync) to false
        else -> I18n.t("sidebar.notSynced") to false
    }
}
