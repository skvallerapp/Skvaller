package io.github.skvallerapp.skvaller

import android.content.res.AssetManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.pow
import uniffi.skvaller_ffi.Font
import uniffi.skvaller_ffi.FontSize
import androidx.compose.ui.text.font.Font as AssetFont

/**
 * The font settings, as the desktop's `fonts.rs` and `scale.rs` have them: the bundled
 * fonts, the desktop's variable ones from the app's assets, for the screens and the
 * reader's document alike, and how the font size scales text.
 */
object Fonts {
    /** In the order the settings list them, as the desktop's. */
    val ALL = listOf(Font.INTER, Font.GEIST, Font.SYSTEM, Font.SOURCE_SERIF, Font.LITERATA, Font.SERIF)

    /** A font's name in the settings: the bundled ones go by their own names in every language. */
    fun name(font: Font): String = when (font) {
        Font.INTER -> "Inter"
        Font.GEIST -> "Geist"
        Font.SYSTEM -> I18n.t("settings.fontNames.system")
        Font.SOURCE_SERIF -> "Source Serif"
        Font.LITERATA -> "Literata"
        Font.SERIF -> I18n.t("settings.fontNames.serif")
    }

    /** A bundled font's family name and its files under `assets/fonts`, upright and italic. */
    private class Bundled(val family: String, val upright: String, val italic: String)

    private fun bundled(font: Font): Bundled? = when (font) {
        Font.INTER -> Bundled("Inter", "inter/Inter-Variable.ttf", "inter/Inter-Italic-Variable.ttf")
        Font.GEIST -> Bundled("Geist", "geist/Geist-Variable.ttf", "geist/Geist-Italic-Variable.ttf")
        Font.SOURCE_SERIF -> Bundled(
            "Source Serif 4",
            "sourceserif4/SourceSerif4-Variable.ttf",
            "sourceserif4/SourceSerif4-Italic-Variable.ttf",
        )
        Font.LITERATA -> Bundled("Literata", "literata/Literata-Variable.ttf", "literata/Literata-Italic-Variable.ttf")
        Font.SYSTEM, Font.SERIF -> null
    }

    /** The weights the screens draw with, Material's components among them. */
    private val WEIGHTS = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

    /** [font] for the screens: each weight an instance of the variable font. */
    fun family(font: Font, assets: AssetManager): FontFamily {
        val files = bundled(font) ?: return if (font == Font.SERIF) FontFamily.Serif else FontFamily.Default
        return FontFamily(
            WEIGHTS.flatMap { weight ->
                listOf(FontStyle.Normal to files.upright, FontStyle.Italic to files.italic).map { (style, file) ->
                    AssetFont(
                        "fonts/$file",
                        assets,
                        weight,
                        style,
                        FontVariation.Settings(FontVariation.weight(weight.weight)),
                    )
                }
            },
        )
    }

    /** Where the reader's document loads a bundled font from: the reader serves it from the assets. */
    const val ORIGIN = "https://appassets.androidplatform.net/fonts/"

    /** The bundled font file a request to [ORIGIN] names, or `null` for any other. */
    fun file(url: String): String? {
        val file = url.removePrefix(ORIGIN).takeIf { it != url } ?: return null
        val all = ALL.mapNotNull(::bundled).flatMap { listOf(it.upright, it.italic) }
        return file.takeIf { it in all }
    }

    /** The `@font-face` rules for the bundled fonts the reader's document uses. */
    fun faces(vararg fonts: Font): String = fonts.distinct().mapNotNull(::bundled).joinToString("\n") { f ->
        listOf("normal" to f.upright, "italic" to f.italic).joinToString("\n") { (style, file) ->
            "@font-face { font-family: '${f.family}'; src: url('$ORIGIN$file'); " +
                "font-weight: 100 900; font-style: $style; }"
        }
    }

    private const val SANS = "system-ui, 'Noto Sans', sans-serif"
    private const val SERIF = "ui-serif, Georgia, 'Noto Serif', serif"

    /** The CSS font stack for [font], as the desktop's `fonts::stack`. */
    fun stack(font: Font): String = when (font) {
        Font.SYSTEM -> SANS
        Font.SERIF -> SERIF
        Font.SOURCE_SERIF, Font.LITERATA -> "'${bundled(font)!!.family}', $SERIF"
        Font.INTER, Font.GEIST -> "'${bundled(font)!!.family}', $SANS"
    }

    /** The font sizes, smallest first; M is the size drawn without the setting. */
    val SIZES = FontSize.entries

    /** A size's name, the same in every language, as clothing sizes are. */
    fun name(size: FontSize): String = size.name

    /**
     * What a size multiplies text by, as the desktop's `scale::factor`: the kind of text's
     * growth from XXXS to XXXL, [range], spread over the nine steps.
     */
    fun factor(size: FontSize, range: Double): Double = range.pow((size.ordinal - 4) / 8.0)

    /** The screens' growth: between the desktop's labels' (1.25) and headlines' (1.8). */
    const val SCREENS = 1.5

    /** The article's body and headline's growth, and its date and source's. */
    const val ARTICLE = 1.4
    const val ARTICLE_META = 1.5
}
