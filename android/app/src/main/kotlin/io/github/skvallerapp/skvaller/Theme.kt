package io.github.skvallerapp.skvaller

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import uniffi.skvaller_ffi.Font
import uniffi.skvaller_ffi.FontSize
import uniffi.skvaller_ffi.Theme

/** The app's colors: the desktop's app.css, each theme, so both look like one app. */
@Immutable
data class Palette(
    val sidebar: Color,
    val list: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val textRead: Color,
    val separator: Color,
    val pressed: Color,
    val accent: Color,
    val iconOn: Color,
    val star: Color,
    val error: Color,
    /** Dialogs and menus. */
    val popover: Color,
)

private val Light = Palette(
    sidebar = Color(0xFFF1F0EE),
    list = Color(0xFFFAFAF9),
    text = Color(0xFF2E2E2D),
    text2 = Color(0xFF61605F),
    text3 = Color(0xFF676665),
    textRead = Color(0xFF767573),
    separator = Color(0x14000000),
    pressed = Color(0x12000000),
    accent = Color(0xFF9A5136),
    iconOn = Color(0xFF9A5136),
    star = Color(0xFFE0A21B),
    error = Color(0xFFB52F28),
    popover = Color(0xFFFAFAF9),
)

private val Dark = Palette(
    sidebar = Color(0xFF1B1B1D),
    list = Color(0xFF202022),
    text = Color(0xFFECECEE),
    text2 = Color(0xFFA0A0A6),
    text3 = Color(0xFF97979D),
    textRead = Color(0xFFA0A0A6),
    separator = Color(0x14FFFFFF),
    pressed = Color(0x14FFFFFF),
    accent = Color(0xFF52709C),
    iconOn = Color(0xFF8AA4C8),
    star = Color(0xFFF0B63A),
    error = Color(0xFFF0776C),
    popover = Color(0xFF2A2A2D),
)

private val Espresso = Palette(
    sidebar = Color(0xFF241815),
    list = Color(0xFF2D211E),
    text = Color(0xFFE0DEDD),
    text2 = Color(0xFFC1BDBC),
    text3 = Color(0xFF9E928D),
    textRead = Color(0xFFC1BDBC),
    separator = Color(0x17FFECE0),
    pressed = Color(0x17FFECE0),
    accent = Color(0xFF9A6342),
    iconOn = Color(0xFFCFA080),
    star = Color(0xFFF0B63A),
    error = Color(0xFFF4847A),
    popover = Color(0xFF382A26),
)

val LocalPalette = staticCompositionLocalOf { Light }

/** The palette of the composition: `colors.text` and so on. */
val colors: Palette @Composable get() = LocalPalette.current

/** Whether [theme] is a dark one, as the system is now for System. */
@Composable
fun isDark(theme: Theme): Boolean = when (theme) {
    Theme.SYSTEM -> isSystemInDarkTheme()
    Theme.LIGHT -> false
    Theme.DARK, Theme.ESPRESSO -> true
}

/**
 * The settings' look: [theme]'s colors, the [ui] font and text scaled by the font size, on
 * top of the system's own text size.
 */
@Composable
fun SkvallerTheme(theme: Theme, ui: Font, size: FontSize, content: @Composable () -> Unit) {
    val dark = isDark(theme)
    val assets = LocalContext.current.assets
    val family = remember(ui) { Fonts.family(ui, assets) }
    val typography = remember(family) { typography(family) }
    val density = LocalDensity.current
    val scaled = Density(density.density, density.fontScale * Fonts.factor(size, Fonts.SCREENS).toFloat())
    val palette = when {
        theme == Theme.ESPRESSO -> Espresso
        dark -> Dark
        else -> Light
    }
    // Material only for what its components draw: text fields, dialogs, switches, the pull
    // indicator.
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = palette.accent,
        // The desktop's --accent-text, white on the accent in both.
        onPrimary = Color.White,
        background = palette.list,
        surface = palette.list,
        onSurface = palette.text,
        onBackground = palette.text,
        error = palette.error,
        onSurfaceVariant = palette.text2,
        outline = palette.text3,
        // Dialogs, and menus.
        surfaceContainerHigh = palette.popover,
        surfaceContainer = palette.popover,
        // A switch's track when off.
        surfaceContainerHighest = palette.sidebar,
    )
    CompositionLocalProvider(LocalPalette provides palette, LocalDensity provides scaled) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}

/** Material's text styles, in [family]. */
private fun typography(family: FontFamily): Typography = with(Typography()) {
    fun TextStyle.f() = copy(fontFamily = family)
    Typography(
        displayLarge.f(), displayMedium.f(), displaySmall.f(),
        headlineLarge.f(), headlineMedium.f(), headlineSmall.f(),
        titleLarge.f(), titleMedium.f(), titleSmall.f(),
        bodyLarge.f(), bodyMedium.f(), bodySmall.f(),
        labelLarge.f(), labelMedium.f(), labelSmall.f(),
    )
}

/**
 * The desktop's icons: Lucide's (lucide.dev, ISC license), as `icons.rs` and the desktop's
 * toolbars have them, on Lucide's 24 dp grid with its 2 dp round stroke; [Icon] tints them.
 * Circles are paths, as `icons.rs` writes them.
 */
object Icons {
    private fun lucide(name: String, vararg paths: String, filled: Boolean = false, stroke: Float = 2f) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (d in paths) {
                addPath(
                    addPathNodes(d),
                    fill = if (filled) SolidColor(Color.Black) else null,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = stroke,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    private const val STAR = "M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595 1.16l5.166.756" +
        "a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611 1.878l.882 5.14a.53.53 0 0 1-.771.56" +
        "l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396 21.01a.53.53 0 0 1-.77-.56l.881-5.139" +
        "a2.122 2.122 0 0 0-.611-1.879L2.16 9.795a.53.53 0 0 1 .294-.906l5.165-.755" +
        "a2.122 2.122 0 0 0 1.597-1.16z"

    /** The unread mark, as the desktop draws it: a circle, filled while unread. */
    private const val MARK = "M4.5 12a7.5 7.5 0 1 0 15 0a7.5 7.5 0 1 0 -15 0"

    val Star = lucide("star", STAR)
    val StarFilled = lucide("star-filled", STAR, filled = true)
    val Dot = lucide("unread", MARK, filled = true, stroke = 1.85f)
    val Circle = lucide("read", MARK, stroke = 1.85f)
    val All = lucide(
        "layers",
        "M12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9" +
            "a1 1 0 0 0 0-1.83z",
        "M2 12a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 12",
        "M2 17a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 17",
    )
    val Check = lucide("circle-check", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0", "m9 12 2 2 4-4")
    val Back = lucide("chevron-left", "m15 18-6-6 6-6")
    val Chevron = lucide("chevron-right", "m9 18 6-6-6-6")
    /** A picker's, as the desktop's. */
    val UpDown = lucide("chevrons-up-down", "m7 15 5 5 5-5", "m7 9 5-5 5 5")
    val Plus = lucide("plus", "M5 12h14", "M12 5v14")
    val Search = lucide("search", "m21 21-4.34-4.34", "M11 3a8 8 0 1 0 0 16 8 8 0 0 0 0-16z")
    val Close = lucide("x", "M18 6 6 18", "m6 6 12 12")

    /** Reader View, off. */
    val SquareText = lucide(
        "square-text",
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
        "M7 8h8",
        "M7 12h10",
        "M7 16h6",
        stroke = 2.25f,
    )

    /** Reader View, on: [SquareText] filled, its lines cut out, as `icons.rs` draws it. */
    val SquareTextFilled = ImageVector.Builder("square-text-filled", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            addPathNodes(
                "M5 1.875h14a3.125 3.125 0 0 1 3.125 3.125v14a3.125 3.125 0 0 1-3.125 3.125H5" +
                    "a3.125 3.125 0 0 1-3.125-3.125V5A3.125 3.125 0 0 1 5 1.875z" +
                    "M7 6.875h8a1.125 1.125 0 0 1 0 2.25h-8a1.125 1.125 0 0 1 0-2.25z" +
                    "M7 10.875h10a1.125 1.125 0 0 1 0 2.25h-10a1.125 1.125 0 0 1 0-2.25z" +
                    "M7 14.875h6a1.125 1.125 0 0 1 0 2.25h-6a1.125 1.125 0 0 1 0-2.25z",
            ),
            pathFillType = PathFillType.EvenOdd,
            fill = SolidColor(Color.Black),
        )
    }.build()
    val Open = lucide(
        "globe",
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0",
        "M12 2a14.5 14.5 0 0 0 0 20 14.5 14.5 0 0 0 0-20",
        "M2 12h20",
    )
    val Folder = lucide(
        "folder",
        "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4" +
            "a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z",
    )
    /** The local account's, as the desktop's add-account list. */
    val Laptop = lucide(
        "laptop-minimal",
        "M18 5a2 2 0 0 1 2 2v8.526a2 2 0 0 0 .212.897l1.068 2.127a1 1 0 0 1-.9 1.45H3.62a1 1 0 0 1-.9-1.45" +
            "l1.068-2.127A2 2 0 0 0 4 15.526V7a2 2 0 0 1 2-2z",
        "M20.054 15.987H3.946",
        stroke = 1.75f,
    )
    val Feed = lucide("rss", "M4 11a9 9 0 0 1 9 9", "M4 4a16 16 0 0 1 16 16", "M4 19a1 1 0 1 0 2 0a1 1 0 1 0 -2 0")
    val Settings = lucide(
        "settings",
        "M9.671 4.136a2.34 2.34 0 0 1 4.659 0 2.34 2.34 0 0 0 3.319 1.915 2.34 2.34 0 0 1 2.33 4.033" +
            " 2.34 2.34 0 0 0 0 3.831 2.34 2.34 0 0 1-2.33 4.033 2.34 2.34 0 0 0-3.319 1.915" +
            " 2.34 2.34 0 0 1-4.659 0 2.34 2.34 0 0 0-3.32-1.915 2.34 2.34 0 0 1-2.33-4.033" +
            " 2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35 6.051a2.34 2.34 0 0 0 3.319-1.915",
        "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0",
    )
}
