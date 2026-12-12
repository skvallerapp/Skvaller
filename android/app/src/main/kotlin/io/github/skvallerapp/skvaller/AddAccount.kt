package io.github.skvallerapp.skvaller

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.skvaller_ffi.AccountRow
import uniffi.skvaller_ffi.SkvallerException
import uniffi.skvaller_ffi.serverUrl

/**
 * A sync service the list offers, as the desktop's `add_account.rs`. All speak the Google
 * Reader API. [server] is a hosted service's API address: its form doesn't ask for one.
 */
private enum class Service(val detail: String, val server: String? = null) {
    TheOldReader("theoldreader.com", "https://theoldreader.com"),
    FreshRss("freshrss.org"),
    Miniflux("miniflux.app"),
    /** Any other server with the Google Reader API. */
    Other("Google Reader API");

    val title: String
        get() = when (this) {
            TheOldReader -> "The Old Reader"
            FreshRss -> "FreshRSS"
            Miniflux -> "Miniflux"
            Other -> I18n.t("services.otherName")
        }

    /** The help on how to get a password the API takes. */
    val help: String get() = I18n.t("services.${name.lowercase()}.help")

    /** What the service calls the user name, as in the `signIn.*` messages. */
    val userField: String get() = if (this == TheOldReader) "email" else "username"

    /** What the service calls the password, as in the `signIn.*` messages. */
    val passwordField: String
        get() = if (this == TheOldReader || this == Miniflux) "password" else "apiPassword"

    companion object {
        /** The service an account's saved API address belongs to, to sign in to it again. */
        fun forServer(server: String): Service {
            val rest = server.substringAfter("://")
            val host = rest.substringBefore('/')
            val path = rest.substringAfter('/', "")
            return when {
                host == "theoldreader.com" -> TheOldReader
                // skvaller-app's FRESHRSS_API, which `serverUrl` adds.
                path.trimEnd('/').endsWith("api/greader.php") -> FreshRss
                else -> Other
            }
        }
    }
}

private val HOSTED = listOf(Service.TheOldReader)
private val SELF_HOSTED = listOf(Service.FreshRss, Service.Miniflux, Service.Other)

/**
 * The services to add an account for, then the chosen one's sign-in form, as the
 * desktop's; and the account that fetches feeds itself, while there is none.
 */
@Composable
fun AddAccountScreen(onBack: () -> Unit, onAdded: (String) -> Unit) {
    var chosen by rememberSaveable { mutableStateOf<Service?>(null) }
    val service = chosen
    if (service != null) {
        SignIn(service, back = { chosen = null }, onAdded = onAdded)
        return
    }
    val store = store
    val scope = rememberCoroutineScope()
    val accounts by load { it.accounts() }
    var error by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    // Unknown until the accounts load: hidden till then, so it doesn't flash.
    val noLocal = accounts?.getOrNull()?.none { it.local } == true

    Column(Modifier.fillMaxSize().background(colors.list)) {
        TopBar(I18n.t("addAccount.title"), onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Text(
                I18n.t("addAccount.intro"),
                color = colors.text2,
                fontSize = 15.sp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )
            Section(I18n.t("addAccount.services")) {
                for (s in HOSTED) ServiceRow(logo(s), s.title, s.detail) { chosen = s }
            }
            Section(I18n.t("addAccount.selfHosted")) {
                for (s in SELF_HOSTED) ServiceRow(logo(s), s.title, s.detail) { chosen = s }
            }
            if (noLocal) {
                Section(I18n.t("addAccount.withoutAccount")) {
                    ServiceRow(Icons.Laptop, I18n.t("addAccount.local"), I18n.t("addAccount.localDetail")) {
                        if (adding) return@ServiceRow
                        adding = true
                        error = null
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { store.skvaller.addLocalAccount() } }
                                .onSuccess { store.bump(); onAdded(it) }
                                .onFailure { if (it !is CancellationException) error = I18n.sentence(it.message.orEmpty()) }
                            adding = false
                        }
                    }
                    error?.let { Text(it, color = colors.error, fontSize = 14.sp, modifier = Modifier.padding(16.dp, 4.dp)) }
                }
            }
        }
    }
}

@Composable
private fun ServiceRow(logo: ImageVector, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Named beside it: nothing to read out.
        Icon(logo, contentDescription = null, tint = colors.text, modifier = Modifier.size(32.dp))
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = colors.text2, fontSize = 13.sp)
        }
        SmallIcon(Icons.Chevron)
    }
}

/**
 * The form to sign in again to [account], whose server rejected its token, filled in
 * but for the password, as the desktop's main window shows in its place. [back] leaves.
 */
@Composable
fun SignInAgain(account: AccountRow, back: () -> Unit) {
    SignIn(
        Service.forServer(account.server.orEmpty()),
        back = back,
        onAdded = {},
        again = account,
        initialError = I18n.t("app.signInAgain", "account" to account.name),
    )
}

/** The sign-in form of [service], filled in from [again] to sign in to it again. */
@Composable
private fun SignIn(
    service: Service,
    back: () -> Unit,
    onAdded: (String) -> Unit,
    again: AccountRow? = null,
    initialError: String? = null,
) {
    val store = store
    val scope = rememberCoroutineScope()
    var server by rememberSaveable { mutableStateOf(again?.server.orEmpty()) }
    var username by rememberSaveable { mutableStateOf(again?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(initialError) }
    // The first field to fill in takes the focus, and the keyboard opens, as the desktop's.
    val first = when {
        again != null -> "password"
        service.server == null -> "server"
        else -> "username"
    }
    val focus = remember { FocusRequester() }
    fun Modifier.first(field: String) = if (field == first) focusRequester(focus) else this
    LaunchedEffect(Unit) { focus.requestFocus() }
    val filled = (service.server != null || server.isNotBlank()) && username.isNotBlank() && password.isNotEmpty()
    val ready = !busy && filled
    val context = LocalContext.current
    var askedLocalNetwork by rememberSaveable { mutableStateOf(false) }

    fun signIn() {
        val address = service.server ?: serverUrl(server, service == Service.FreshRss).also { server = it }
        // Any other server is named after its address.
        val name = service.title.takeIf { service != Service.Other }
        // Busy at once, so a second Done or tap in the same frame doesn't sign in again.
        busy = true
        error = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { store.skvaller.signIn(address, username, password, name) } }
                .onSuccess { password = ""; store.bump(); onAdded(it) }
                .onFailure { if (it !is CancellationException) error = signInError(service, it) }
            busy = false
        }
    }

    val localNetwork = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        askedLocalNetwork = true
        busy = false
        // Not after the activity was recreated behind the dialog: the password is gone.
        if (filled) signIn()
    }

    fun submit() {
        // `busy` read live: `ready` is from the last composition, so a second Done or tap in
        // the same frame still sees it true.
        if (busy || !filled) return
        // Android 17 blocks the local network until allowed, where a self-hosted server often
        // is, and a blocked connection only times out. So the form asks before signing in to
        // one, once per form, and signs in whatever the answer: the server may be on the
        // internet.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN && service.server == null && !askedLocalNetwork &&
            context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) {
            // Busy until the answer, which signing in follows: a second tap would ask
            // again, and Android answers that at once, as denied.
            busy = true
            localNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            signIn()
        }
    }

    // Always handled: while signing in, Back would otherwise leave the screen, and the
    // account the sign-in adds would never open.
    BackHandler { if (!busy) back() }
    Column(Modifier.fillMaxSize().background(colors.list)) {
        TopBar(I18n.t(if (again == null) "addAccount.title" else "signIn.submit"), onBack = back, backEnabled = !busy)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(logo(service), contentDescription = null, tint = colors.text, modifier = Modifier.size(28.dp))
                Text(
                    again?.name ?: service.title,
                    color = colors.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(start = 12.dp).semantics { heading() },
                )
            }
            if (service.server == null) {
                OutlinedTextField(
                    server, { server = it }, Modifier.fillMaxWidth().first("server"),
                    label = { Text(I18n.t("signIn.server")) }, singleLine = true,
                    placeholder = { Text("https://rss.example.com") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                )
            }
            OutlinedTextField(
                username, { username = it }, Modifier.fillMaxWidth().first("username"),
                label = { Text(I18n.t("signIn.${service.userField}")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (service.userField == "email") KeyboardType.Email else KeyboardType.Text,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
            )
            OutlinedTextField(
                password, { password = it }, Modifier.fillMaxWidth().first("password"),
                label = { Text(I18n.t("signIn.${service.passwordField}")) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            Text(
                I18n.t("common.twoSentences", "first" to service.help, "second" to I18n.t("signIn.tokenOnly")),
                color = colors.text3,
                fontSize = 13.sp,
            )
            error?.let { Text(it, color = colors.error, fontSize = 14.sp) }
            Button(onClick = ::submit, enabled = ready, modifier = Modifier.fillMaxWidth()) {
                Text(I18n.t(if (busy) "signIn.signingIn" else "signIn.submit"))
            }
        }
    }
}

/** Why signing in failed, in the service's own words for its user name and password. */
private fun signInError(service: Service, e: Throwable): String = when (e) {
    is SkvallerException.Unauthorized -> I18n.t("signIn.wrong.${service.userField}.${service.passwordField}")
    is SkvallerException.BadUrl -> I18n.t("signIn.badUrl")
    is SkvallerException.Network ->
        if (service.server != null) I18n.t("signIn.networkService", "service" to service.title)
        else I18n.t("signIn.networkServer")
    else -> I18n.sentence(e.message.orEmpty())
}

/**
 * The service's mark, as the desktop draws it, tinted as an icon; a feed icon for any
 * other server. The marks are their owners', used to name the service.
 */
private fun logo(service: Service): ImageVector = when (service) {
    Service.TheOldReader -> Logos.TheOldReader
    Service.FreshRss -> Logos.FreshRss
    Service.Miniflux -> Logos.Miniflux
    Service.Other -> Icons.Feed
}

private object Logos {
    private val ink = SolidColor(Color.Black)

    /** freshrss.org, AGPL-3.0, without its white disc. */
    val FreshRss = ImageVector.Builder("freshrss", 24.dp, 24.dp, 256f, 256f).apply {
        addPath(addPathNodes("M95 128a33 33 0 1 0 66 0a33 33 0 1 0 -66 0"), fill = ink)
        addPath(addPathNodes("M12 128a116 116 0 1 1 116 116"), stroke = ink, strokeLineWidth = 24f, strokeAlpha = 0.3f)
        addPath(addPathNodes("M54 128a74 74 0 1 1 74 74"), stroke = ink, strokeLineWidth = 24f, strokeAlpha = 0.3f)
        addPath(
            addPathNodes("M128 12a116 116 0 0 1 116 116M128 54a74 74 0 0 1 74 74"),
            stroke = ink,
            strokeLineWidth = 24f,
            strokeLineCap = StrokeCap.Butt,
        )
    }.build()

    /** miniflux.app, Apache-2.0, without its background: its 432 × 300 box, from (37, 102). */
    val Miniflux = ImageVector.Builder("miniflux", 24.dp, 16.67.dp, 432f, 300f).apply {
        group(translationX = -37f, translationY = -102f) {
            addPath(addPathNodes(MINIFLUX), fill = ink)
        }
    }.build()

    /** From github.com/theoldreader/api, media/oldreader-icon.svg. */
    val TheOldReader = ImageVector.Builder("theoldreader", 24.dp, 24.dp, 612f, 612f).apply {
        addPath(addPathNodes(THE_OLD_READER), fill = ink)
    }.build()

    private const val MINIFLUX = "M178.24,117a95.75,95.75,0,0,1,45.48-11q50.36,0,64.16,43.8a139.1,139.1,0,0,1,37.57-31.07q22.13-12" +
    ".73,49.34-12.73,37.77,0,54,23.08T445,198.38v174c0,4.35.61,7.3,1.83,8.88s3.86,3,7.92,4.14L469,390" +
    ".14v10.65H384.53q-11,0-15.83-8.29t-4.88-24.86V187.73q0-26.64-5.89-37.88T338.24,138.6q-21.93,0-46" +
    ".7,26A210,210,0,0,1,294,198.38v174c0,4.35.61,7.3,1.83,8.88s3.86,3,7.92,4.14l14.21,4.74v10.65H233" +
    ".47q-11,0-15.84-8.29t-4.88-24.86V187.73q0-26.64-5.88-37.88t-19.7-11.25q-21.53,0-44.26,23.68v210." +
    "1c0,4.35.6,7.4,1.82,9.17s3.72,3.26,7.52,4.44l13.8,4.15v10.65H37.73V390.14l14.21-4.74q6.09-1.77,7" +
    ".92-4.14c1.22-1.58,1.83-4.53,1.83-8.88V148.67q0-6.51-1.83-8.88t-7.92-4.15l-14.21-4.73V120.26l97." +
    "46-17.76h6.9v41.43A142.53,142.53,0,0,1,178.24,117Z"

    private const val THE_OLD_READER = "M566.3,421.7l-51.1-51.1c32.7-20,54.7-56,54.7-97.1c0-62.8-51.1-113.9-113.9-113.9H350.1c-0.1,0-0.2" +
    ",0-0.3,0 c-0.7,0-1.5,0.1-2.2,0.2c-0.3,0.1-0.7,0.1-1,0.2c-0.7,0.1-1.3,0.4-2,0.6c-0.4,0.1-0.7,0.2-" +
    "1.1,0.4c-0.6,0.2-1.1,0.6-1.6,0.9 c-0.4,0.2-0.8,0.4-1.1,0.7c-0.1,0.1-0.3,0.2-0.4,0.3c-0.4,0.3-0.6" +
    ",0.6-1,0.9c-0.3,0.3-0.7,0.6-1,0.9c-0.4,0.5-0.8,0.9-1.2,1.4 c-0.3,0.4-0.5,0.7-0.8,1.1c-0.3,0.5-0." +
    "6,1-0.9,1.6c-0.2,0.4-0.4,0.8-0.6,1.3c-0.2,0.5-0.4,1.1-0.5,1.6c-0.1,0.5-0.3,0.9-0.3,1.4 c-0.1,0.6" +
    "-0.1,1.2-0.2,1.8c0,0.3-0.1,0.7-0.1,1c0,0.1,0,0.3,0,0.4c0,0.6,0.1,1.2,0.2,1.8c0.1,0.5,0.1,1,0.2,1" +
    ".5 c0.1,0.5,0.3,0.9,0.4,1.4c0.2,0.6,0.4,1.1,0.6,1.7c0.2,0.4,0.4,0.7,0.6,1.1c0.3,0.6,0.7,1.2,1.1," +
    "1.7c0.1,0.1,0.1,0.2,0.2,0.3 c19.2,25.5,29.3,55.9,29.3,87.9c0,80.7-65.7,146.4-146.4,146.4S73.5,35" +
    "4.2,73.5,273.5c0-5.5,0.4-10.9,1-16.3h32.8 c-0.8,5.4-1.2,10.8-1.2,16.3c0,62.8,51.1,113.9,113.9,11" +
    "3.9s113.9-51.1,113.9-113.9s-51.1-113.9-113.9-113.9H93 c-9,0-16.3,7.3-16.3,16.3S84,192.1,93,192.1" +
    "h126.9c44.9,0,81.3,36.5,81.3,81.3s-36.5,81.3-81.3,81.3s-81.3-36.5-81.3-81.3 c0-5.5,0.6-10.9,1.7-" +
    "16.3H174c-1.8,5.1-2.8,10.6-2.8,16.3c0,26.9,21.9,48.8,48.8,48.8s48.8-21.9,48.8-48.8 c0-26.9-21.9-" +
    "48.8-48.8-48.8H60.4c-8.1,0-14.8,6-16,13.8c-2.3,11.4-3.4,23.2-3.4,35c0,98.7,80.3,179,179,179 c81." +
    "8,0,150.8-55.1,172.1-130.2H456c26.9,0,48.8-21.9,48.8-48.8c0-26.9-21.9-48.8-48.8-48.8h-64c-3.2-11" +
    ".2-7.4-22.1-12.7-32.5H456 c44.9,0,81.3,36.5,81.3,81.3s-36.5,81.3-81.3,81.3l-32.5-0.1c-9,0-16.3,7" +
    ".3-16.3,16.3c0,0.1,0,0.3,0,0.4c0,0.2-0.1,0.5-0.1,0.7v64 c0,9,7.3,16.3,16.3,16.3s16.3-7.3,16.3-16" +
    ".3v-48.8l16.3,0c9.2,0,18.1-1.2,26.6-3.3l60.6,60.6c3.2,3.2,7.3,4.8,11.5,4.8 s8.3-1.6,11.5-4.8C572" +
    ".6,438.4,572.6,428.1,566.3,421.7z M236.2,273.5c0,9-7.3,16.3-16.3,16.3c-9,0-16.3-7.3-16.3-16.3 c0" +
    "-9,7.3-16.3,16.3-16.3C228.9,257.2,236.2,264.5,236.2,273.5z M456,257.2c9,0,16.3,7.3,16.3,16.3c0,9" +
    "-7.3,16.3-16.3,16.3h-57.9 c0.5-5.4,0.8-10.8,0.8-16.3c0-5.5-0.3-10.9-0.8-16.3H456z"
}
