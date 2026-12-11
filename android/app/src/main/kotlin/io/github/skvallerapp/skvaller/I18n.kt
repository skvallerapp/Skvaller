package io.github.skvallerapp.skvaller

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import org.json.JSONObject

/**
 * The app's text, from the desktop's `locales/`, as the desktop's `i18n` reads it: flat
 * keys, `{name}` placeholders, and `<key>_one` and `<key>_other` for a number. In the
 * language the settings choose, or the system's; English where a language lacks a key.
 */
object I18n {
    private lateinit var context: Context

    /** The tags of the languages the app has, such as `sv`: one file each. */
    lateinit var languages: List<String>
        private set

    // State, so the screens show a language chosen at once.
    private var messages by mutableStateOf(emptyMap<String, String>())

    fun init(context: Context) {
        this.context = context.applicationContext
        languages = context.assets.list("locales").orEmpty().map { it.removeSuffix(".json") }.sorted()
        use(null)
    }

    /** Shows the text in [language], a tag from [languages], or the system's when `null`. */
    fun use(language: String?) {
        val tag = language?.takeIf { it in languages } ?: system()
        if (tag == shown) return
        shown = tag
        messages = read("en") + if (tag == "en") emptyMap() else read(tag)
    }

    /** The language [messages] are in. */
    private var shown: String? = null

    /** The first of the system's languages the app has, or English. */
    private fun system(): String {
        val locales = context.resources.configuration.locales
        return (0 until locales.size()).map { locales[it] }.firstNotNullOfOrNull { locale ->
            listOf(locale.toLanguageTag(), locale.language).firstOrNull { it in languages }
        } ?: "en"
    }

    private fun read(tag: String): Map<String, String> {
        val json = JSONObject(context.assets.open("locales/$tag.json").bufferedReader().use { it.readText() })
        return json.keys().asSequence().associateWith { json.getString(it) }
    }

    /** A language's name in that language: "Svenska". */
    fun name(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
    }

    /** The message for [key] with each `{name}` filled in, or the key itself when there is none. */
    fun t(key: String, vararg args: Pair<String, String>): String =
        args.fold(messages[key] ?: key) { text, (name, value) -> text.replace("{$name}", value) }

    /** An error's text from the app as a sentence, as the desktop shows it: "Could not reach the server." */
    fun sentence(text: String): String {
        val out = text.trim().replaceFirstChar { it.uppercase() }
        return if (out.isEmpty() || out.last() in ".!?") out else "$out."
    }

    /** The plural form of [key] for [count], with `{count}` filled in. */
    fun count(key: String, count: Long): String =
        t(if (count == 1L) "${key}_one" else "${key}_other", "count" to count.toString())
}
