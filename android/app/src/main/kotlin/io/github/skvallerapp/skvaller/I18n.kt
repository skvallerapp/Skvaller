package io.github.skvallerapp.skvaller

import android.content.Context
import org.json.JSONObject

/**
 * The app's text, from the desktop's `locales/en.json`, as the desktop's `i18n` reads it:
 * flat keys, `{name}` placeholders, and `<key>_one` and `<key>_other` for a number.
 * Only English until there is a language setting.
 */
object I18n {
    private var messages: Map<String, String> = emptyMap()

    fun load(context: Context) {
        val json = JSONObject(context.assets.open("locales/en.json").bufferedReader().use { it.readText() })
        messages = json.keys().asSequence().associateWith { json.getString(it) }
    }

    /** The message for [key] with each `{name}` filled in, or the key itself when there is none. */
    fun t(key: String, vararg args: Pair<String, String>): String =
        args.fold(messages[key] ?: key) { text, (name, value) -> text.replace("{$name}", value) }

    /** The plural form of [key] for [count], with `{count}` filled in. */
    fun count(key: String, count: Long): String =
        t(if (count == 1L) "${key}_one" else "${key}_other", "count" to count.toString())
}
