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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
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
        surfaceContainerHigh = palette.popover,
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

/** Line icons on a 24 dp grid, drawn with a 2 dp stroke; [Icon] tints them. */
object Icons {
    private fun line(name: String, filled: Boolean = false, block: PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
            fill = if (filled) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        ).build()

    private fun PathBuilder.star() {
        moveTo(12f, 3.5f); lineTo(14.6f, 8.9f); lineTo(20.5f, 9.6f); lineTo(16.2f, 13.7f)
        lineTo(17.3f, 19.6f); lineTo(12f, 16.7f); lineTo(6.7f, 19.6f); lineTo(7.8f, 13.7f)
        lineTo(3.5f, 9.6f); lineTo(9.4f, 8.9f); close()
    }

    private fun PathBuilder.circle(r: Float) {
        moveTo(12f - r, 12f)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 12f + r, y1 = 12f)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 12f - r, y1 = 12f)
        close()
    }

    val Star = line("star") { star() }
    val StarFilled = line("star-filled", filled = true) { star() }
    val Dot = line("dot", filled = true) { circle(4f) }
    val Circle = line("circle") { circle(5f) }
    val All = line("all") {
        moveTo(5f, 7f); lineTo(19f, 7f)
        moveTo(5f, 12f); lineTo(19f, 12f)
        moveTo(5f, 17f); lineTo(19f, 17f)
    }
    val Check = line("check") { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) }
    val Back = line("back") { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f) }
    val Chevron = line("chevron") { moveTo(10f, 6f); lineTo(16f, 12f); lineTo(10f, 18f) }
    val Settings = line("settings") {
        moveTo(4f, 6f); lineTo(20f, 6f); moveTo(9f, 3.5f); lineTo(9f, 8.5f)
        moveTo(4f, 12f); lineTo(20f, 12f); moveTo(15f, 9.5f); lineTo(15f, 14.5f)
        moveTo(4f, 18f); lineTo(20f, 18f); moveTo(7f, 15.5f); lineTo(7f, 20.5f)
    }
    val Plus = line("plus") { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) }
    val Open = line("open") {
        moveTo(14f, 5f); lineTo(19f, 5f); lineTo(19f, 10f)
        moveTo(19f, 5f); lineTo(11f, 13f)
        moveTo(17f, 14f); lineTo(17f, 19f); lineTo(5f, 19f); lineTo(5f, 7f); lineTo(10f, 7f)
    }
    val Folder = line("folder") {
        moveTo(3.5f, 7f); lineTo(3.5f, 18f); lineTo(20.5f, 18f); lineTo(20.5f, 8.5f)
        lineTo(11.5f, 8.5f); lineTo(9.5f, 6f); lineTo(3.5f, 6f); close()
    }
    val Feed = line("feed") {
        moveTo(6f, 18f); lineTo(6.01f, 18f)
        moveTo(6f, 12f); arcTo(6f, 6f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 12f, y1 = 18f)
        moveTo(6f, 6f); arcTo(12f, 12f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 18f, y1 = 18f)
    }
}
