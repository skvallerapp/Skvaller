package io.github.skvallerapp.skvaller

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import uniffi.skvaller_ffi.ChangeListener
import uniffi.skvaller_ffi.Filter
import uniffi.skvaller_ffi.Skvaller

/**
 * The app as the screens see it: the Rust app, a revision that every cache change and
 * sync status bumps, so the screens load again, and the bottom bar's filter.
 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("skvaller", Context.MODE_PRIVATE)
    private val dataDir = context.filesDir.resolve("data").path
    private val configDir = context.filesDir.resolve("config").path

    /** The app, opened on first use: call it off the main thread. */
    val skvaller: Skvaller by lazy {
        Skvaller.open(dataDir, configDir, seed = if (BuildConfig.DEBUG) SEED else 0u).also {
            it.watch(object : ChangeListener {
                override fun onChange(accountId: String?) = bump()
                override fun onStatus(accountId: String) = bump()
            })
        }
    }

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision

    /** Loads every screen again, as after a change the app made itself. */
    fun bump() = _revision.update { it + 1 }

    /** The bottom bar's choice, kept between launches. */
    var filter: Filter by mutableStateOf(
        prefs.getString(FILTER, null)?.let { runCatching { Filter.valueOf(it) }.getOrNull() } ?: Filter.UNREAD,
    )
        private set

    fun choose(filter: Filter) {
        this.filter = filter
        prefs.edit().putString(FILTER, filter.name).apply()
    }

    /** Article previews by account and article, as rows scroll back into view. */
    val previews = LruCache<String, String>(1000)

    private val icons = LruCache<String, Icon>(500)

    /** A feed's favicon from its `data:` URL, decoded once. */
    fun icon(dataUrl: String?): ImageBitmap? {
        if (dataUrl == null) return null
        icons.get(dataUrl)?.let { return it.bitmap }
        val bitmap = runCatching {
            val bytes = Base64.decode(dataUrl.substringAfter(','), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
        icons.put(dataUrl, Icon(bitmap))
        return bitmap
    }

    private class Icon(val bitmap: ImageBitmap?)

    private companion object {
        const val FILTER = "filter"
        /** Synthetic articles in a debug build's first launch, to test the list at 5,000. */
        const val SEED = 5000u
    }
}
