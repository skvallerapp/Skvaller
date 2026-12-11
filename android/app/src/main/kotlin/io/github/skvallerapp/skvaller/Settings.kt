package io.github.skvallerapp.skvaller

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uniffi.skvaller_ffi.AccountChange
import uniffi.skvaller_ffi.Clock
import uniffi.skvaller_ffi.DateFormat
import uniffi.skvaller_ffi.Filter
import uniffi.skvaller_ffi.MarkReadOn
import uniffi.skvaller_ffi.SyncSchedule
import uniffi.skvaller_ffi.Theme

/**
 * The settings shared by all accounts, those the desktop's that a phone has use for:
 * the language, dates and times, the theme, marking as read and the fonts.
 */
@Composable
fun SettingsScreen(back: () -> Unit) {
    val store = store
    val settings = store.settings
    Column(Modifier.fillMaxSize().background(colors.list)) {
        TopBar(I18n.t("settings.label"), onBack = back)
        // None when the app failed to open, which the accounts screen says.
        if (settings == null) return@Column
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Section(I18n.t("settings.languageRegion")) {
                ChoiceRow(
                    I18n.t("settings.language"),
                    listOf(null) + I18n.languages,
                    settings.language,
                    name = { it?.let(I18n::name) ?: I18n.t("settings.languages.system") },
                ) { store.save(settings.copy(language = it)) }
                ChoiceRow(
                    I18n.t("settings.clock"),
                    listOf(Clock.SYSTEM, Clock.H24, Clock.H12),
                    settings.clock,
                    name = { I18n.t("settings.clocks.${it.name.lowercase()}") },
                ) { store.save(settings.copy(clock = it)) }
                // Each order shown as today's date in it.
                ChoiceRow(
                    I18n.t("settings.dateFormat"),
                    listOf(DateFormat.SYSTEM, DateFormat.DAY_MONTH, DateFormat.MONTH_DAY, DateFormat.ISO),
                    settings.dateFormat,
                    name = { if (it == DateFormat.SYSTEM) I18n.t("settings.dateFormats.system") else Dates.today(it) },
                ) { store.save(settings.copy(dateFormat = it)) }
            }
            Section(I18n.t("settings.colors")) {
                ChoiceRow(
                    I18n.t("settings.theme"),
                    listOf(Theme.SYSTEM, Theme.LIGHT, Theme.DARK, Theme.ESPRESSO),
                    settings.theme,
                    name = { I18n.t("settings.themes.${it.name.lowercase()}") },
                ) { store.save(settings.copy(theme = it)) }
            }
            Section(I18n.t("settings.markingRead")) {
                ChoiceRow(
                    I18n.t("settings.markReadOn"),
                    listOf(MarkReadOn.OPEN, MarkReadOn.DELAY, MarkReadOn.MANUAL),
                    settings.markReadOn,
                    name = { I18n.t("settings.markReadModes.${it.name.lowercase()}") },
                ) { store.save(settings.copy(markReadOn = it)) }
                SwitchRow(I18n.t("settings.confirmMarkAll"), settings.confirmMarkAllRead) {
                    store.save(settings.copy(confirmMarkAllRead = it))
                }
            }
            Section(I18n.t("settings.fonts")) {
                ChoiceRow(I18n.t("settings.uiFont"), Fonts.ALL, settings.uiFont, Fonts::name) {
                    store.save(settings.copy(uiFont = it))
                }
                ChoiceRow(I18n.t("settings.headlineFont"), Fonts.ALL, settings.headlineFont, Fonts::name) {
                    store.save(settings.copy(headlineFont = it))
                }
                ChoiceRow(I18n.t("settings.articleFont"), Fonts.ALL, settings.articleFont, Fonts::name) {
                    store.save(settings.copy(articleFont = it))
                }
                ChoiceRow(I18n.t("settings.fontSize"), Fonts.SIZES, settings.fontSize, Fonts::name) {
                    store.save(settings.copy(fontSize = it))
                }
            }
        }
    }
}

/** The sync schedules, in the order offered, as the desktop offers them. */
private val SCHEDULES = listOf(
    SyncSchedule.OnStart,
    SyncSchedule.Every(5u),
    SyncSchedule.Every(15u),
    SyncSchedule.Every(30u),
    SyncSchedule.Every(60u),
    SyncSchedule.Manual,
)

/** How long read articles stay, in days. */
private val KEEP_READ = listOf(7u, 14u, 30u, 90u)

/** How long unread articles stay, in days; 0 keeps them. */
private val KEEP_UNREAD = listOf(30u, 90u, 180u, 365u, 0u)

/**
 * An account's name, its sync schedule and how long it keeps articles, and removing it,
 * which goes back to the accounts with [onRemoved].
 */
@Composable
fun AccountSettingsScreen(accountId: String, push: (Any) -> Unit, back: () -> Unit, onRemoved: () -> Unit) {
    val store = store
    val loaded by load(accountId) { it.accountSettings(accountId) }
    val account = loaded?.getOrNull()
    var removing by remember { mutableStateOf(false) }
    // What the name field holds once edited; saved on Done and as the screen closes.
    var name by rememberSaveable(accountId) { mutableStateOf<String?>(null) }

    fun update(change: AccountChange) = store.change { it.updateAccount(accountId, change) }

    // Not by the loaded name: as the screen closes, it no longer holds it. A blank name
    // isn't saved, and the field shows the name again.
    fun saveName() {
        val edited = name?.trim()
        if (edited.isNullOrEmpty()) name = null else update(AccountChange(description = edited))
    }

    val latestSave by rememberUpdatedState(::saveName)
    DisposableEffect(accountId) { onDispose { latestSave() } }

    Column(Modifier.fillMaxSize().background(colors.list)) {
        TopBar(account?.name.orEmpty(), onBack = back)
        loaded?.exceptionOrNull()?.let { Message(it.message.orEmpty(), colors.error) }
        if (account == null) return@Column
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding()) {
            Section(I18n.t("settings.general")) {
                val focus = LocalFocusManager.current
                OutlinedTextField(
                    name ?: account.name,
                    { name = it },
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    label = { Text(I18n.t("settings.accountName")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        saveName()
                        focus.clearFocus()
                    }),
                )
                account.server?.let { ValueRow(I18n.t("settings.server"), it) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { push(ReaderViewKey(accountId)) }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(I18n.t("settings.readerViewRow"), color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    SmallIcon(Icons.Chevron)
                }
            }
            Section(I18n.t("settings.syncing"), note = I18n.t("settings.keepStarredNote")) {
                ChoiceRow(I18n.t("settings.syncSchedule"), SCHEDULES, account.sync, ::scheduleName) {
                    update(AccountChange(sync = it))
                }
                ChoiceRow(I18n.t("settings.keepRead"), KEEP_READ, account.keepReadDays, ::period) {
                    update(AccountChange(keepReadDays = it))
                }
                // A sync service keeps its own unread articles.
                if (account.server == null) {
                    ChoiceRow(I18n.t("settings.keepUnread"), KEEP_UNREAD, account.keepUnreadDays, ::period) {
                        update(AccountChange(keepUnreadDays = it))
                    }
                }
            }
            Section(I18n.t("settings.account")) {
                Text(
                    I18n.t("settings.removeAccount"),
                    color = colors.error,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { removing = true }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                )
            }
        }
    }

    if (removing && account != null) {
        RemoveDialog(account.name, local = account.server == null, onDismiss = { removing = false }) {
            removing = false
            // Not saved over the account removed.
            name = null
            store.change { it.removeAccount(accountId) }
            onRemoved()
        }
    }
}

/** Which of the account's feeds open their articles in Reader View, as the desktop's page. */
@Composable
fun ReaderViewSettingsScreen(accountId: String, back: () -> Unit) {
    val store = store
    val loaded by load(accountId) { s ->
        s.library(accountId, Filter.ALL).let { lib -> lib.folders.flatMap { it.feeds } + lib.feeds }
            .sortedBy { it.title.lowercase() }
    }
    val set = remember(accountId) { mutableStateMapOf<String, Boolean>() }
    // Loaded again, the switches show what was saved, a failed save too.
    LaunchedEffect(loaded) { set.clear() }
    Column(Modifier.fillMaxSize().background(colors.list)) {
        TopBar(I18n.t("settings.readerView"), onBack = back)
        loaded?.exceptionOrNull()?.let { Message(it.message.orEmpty(), colors.error) }
        val feeds = loaded?.getOrNull() ?: return@Column
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            if (feeds.isEmpty()) Message(I18n.t("settings.noSubscriptions"))
            for (feed in feeds) {
                // As set here, at once: a second tap before the screen loads again turns it back.
                SwitchRow(feed.title, set[feed.id] ?: feed.readerView) { on ->
                    set[feed.id] = on
                    store.change { it.setFeedReaderView(accountId, feed.id, on) }
                }
            }
            Text(I18n.t("settings.readerViewNote"), color = colors.text3, fontSize = 13.sp, modifier = Modifier.padding(16.dp, 8.dp))
        }
    }
}

private fun scheduleName(schedule: SyncSchedule): String = when (schedule) {
    SyncSchedule.OnStart -> I18n.t("settings.syncSchedules.onStart")
    SyncSchedule.Manual -> I18n.t("settings.syncSchedules.manual")
    is SyncSchedule.Every -> if (schedule.v1 == 60u) {
        I18n.t("settings.syncSchedules.everyHour")
    } else {
        I18n.count("settings.syncSchedules.everyMinutes", schedule.v1.toLong())
    }
}

/** A number of days as the desktop names it: in years, months or weeks when it is whole ones. */
private fun period(days: UInt): String {
    val d = days.toLong()
    return when {
        d == 0L -> I18n.t("settings.keepForever")
        d == 365L -> I18n.count("settings.years", 1)
        d % 30 == 0L -> I18n.count("settings.months", d / 30)
        d % 7 == 0L -> I18n.count("settings.weeks", d / 7)
        else -> I18n.count("settings.days", d)
    }
}

/** Asks before removing the account named [name], saying what is lost. */
@Composable
private fun RemoveDialog(name: String, local: Boolean, onDismiss: () -> Unit, onRemove: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(I18n.t("settings.removeQuestion", "account" to name)) },
        text = { Text(I18n.t(if (local) "settings.removeLocal" else "settings.removeSync")) },
        confirmButton = { TextButton(onClick = onRemove) { Text(I18n.t("settings.remove"), color = colors.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(I18n.t("common.cancel")) } },
    )
}

/** A group of rows under a heading, with [note] below it. */
@Composable
private fun Section(title: String, note: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Text(
        title,
        color = colors.text3,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp)
            .semantics { heading() },
    )
    Column(content = content)
    note?.let { Text(it, color = colors.text3, fontSize = 13.sp, modifier = Modifier.padding(16.dp, 4.dp)) }
}

/** A label with a value at its end, as [ChoiceRow] and the server's address show. */
@Composable
private fun ValueRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Text(value, color = colors.text3, fontSize = 15.sp, modifier = Modifier.padding(start = 16.dp))
    }
}

/** A setting with one of [choices], picked in a dialog. [selected] may be none of them. */
@Composable
private fun <T> ChoiceRow(label: String, choices: List<T>, selected: T, name: (T) -> String, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ValueRow(label, name(selected), Modifier.clickable(role = Role.Button) { open = true })
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = {
                Column(Modifier.selectableGroup()) {
                    for (choice in choices) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(choice == selected, role = Role.RadioButton) {
                                    open = false
                                    if (choice != selected) onChoose(choice)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = choice == selected, onClick = null)
                            Text(name(choice), fontSize = 16.sp, modifier = Modifier.padding(start = 16.dp))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { open = false }) { Text(I18n.t("common.cancel")) } },
        )
    }
}

/** A setting that is on or off. */
@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(on, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null, modifier = Modifier.padding(start = 16.dp))
    }
}
