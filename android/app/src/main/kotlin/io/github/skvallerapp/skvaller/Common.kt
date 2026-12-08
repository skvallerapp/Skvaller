package io.github.skvallerapp.skvaller

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.skvaller_ffi.Filter
import uniffi.skvaller_ffi.Skvaller

val store: Store
    @Composable get() = (LocalContext.current.applicationContext as SkvallerApplication).store

/**
 * What [block] reads from the app, off the main thread, loaded again on every change to
 * the app and on each of [keys]. `null` until the first load.
 */
@Composable
fun <T> load(vararg keys: Any?, block: (Skvaller) -> T): State<Result<T>?> {
    val store = store
    val revision by store.revision.collectAsState()
    return produceState<Result<T>?>(null, revision, *keys) {
        value = runCatching { withContext(Dispatchers.IO) { block(store.skvaller) } }
    }
}

val zone: ZoneId get() = ZoneId.systemDefault()
private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
private val shortDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

fun date(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

fun time(millis: Long): String = Instant.ofEpochMilli(millis).atZone(zone).format(timeFormat)

/** A day as the list's headers name it: Today, Yesterday (the system's words), or the full date. */
fun dayName(day: LocalDate): String {
    val today = LocalDate.now(zone)
    if (day != today && day != today.minusDays(1)) return day.format(dateFormat)
    val millis = day.atStartOfDay(zone).toInstant().toEpochMilli()
    return DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString()
}

/** When something happened, as the accounts screen says it: "Today at 19:51". */
fun moment(millis: Long): String {
    val day = date(millis)
    val today = LocalDate.now(zone)
    return when (day) {
        today -> I18n.t("format.today", "time" to time(millis))
        today.minusDays(1) -> I18n.t("format.yesterday", "time" to time(millis))
        else -> "${day.format(shortDate)}, ${time(millis)}"
    }
}

/** The empty list's message for [filter]. */
fun emptyText(filter: Filter): String = when (filter) {
    Filter.UNREAD -> I18n.t("views.unread.empty")
    Filter.STARRED -> I18n.t("views.starred.empty")
    Filter.ALL -> I18n.t("views.all.empty")
}

/** A screen's title bar: a back button when there is somewhere to go back to. */
@Composable
fun TopBar(
    title: String,
    onBack: (() -> Unit)?,
    /** The width each side holds, the back button's and the actions', so the title centers. */
    sides: Dp = 96.dp,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .background(colors.sidebar)
            .statusBarsPadding()
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(sides)) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Back, contentDescription = "Back", tint = colors.text2)
                }
            }
        }
        Text(
            title,
            color = colors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        Row(Modifier.width(sides), horizontalArrangement = Arrangement.End, content = actions)
    }
}

/** The filter bar along the bottom: Starred, Unread, All, with [leading] at its start. */
@Composable
fun BottomBar(leading: @Composable () -> Unit = {}) {
    val store = store
    Row(
        Modifier
            .background(colors.sidebar)
            .navigationBarsPadding()
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(56.dp)) { leading() }
        Spacer(Modifier.weight(1f))
        for ((filter, icon, label) in listOf(
            Triple(Filter.STARRED, Icons.Star, I18n.t("views.starred.label")),
            Triple(Filter.UNREAD, Icons.Dot, I18n.t("views.unread.label")),
            Triple(Filter.ALL, Icons.All, I18n.t("views.all.label")),
        )) {
            val on = store.filter == filter
            IconButton(onClick = { store.choose(filter) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                Icon(icon, contentDescription = label, tint = if (on) colors.iconOn else colors.text3)
            }
        }
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.width(56.dp))
    }
}

/** A count at the end of a row, as the sidebar shows it. */
@Composable
fun Count(count: Long, color: Color = colors.text3) {
    if (count > 0) {
        Text(count.toString(), color = color, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
fun Separator(indent: Int = 16) {
    Box(
        Modifier
            .padding(start = indent.dp)
            .fillMaxWidth()
            .height(1.dp)
            .background(colors.separator),
    )
}

@Composable
fun Message(text: String, color: Color = colors.text3) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = color, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}

@Composable
fun SmallIcon(icon: ImageVector, tint: Color = colors.text3) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
}
