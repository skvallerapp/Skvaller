package io.github.skvallerapp.skvaller

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uniffi.skvaller_ffi.AppSettings
import uniffi.skvaller_ffi.ChangeListener
import uniffi.skvaller_ffi.Filter
import uniffi.skvaller_ffi.Skvaller

/**
 * The app as the screens see it: the Rust app, a revision that every cache change and
 * sync status bumps, so the screens load again, the settings, and the bottom bar's filter.
 */
class Store(context: Context) {
    private val context = context.applicationContext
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

    /**
     * Work that outlives the screen that starts it, such as a save as a screen closes. One
     * at a time, so changes are saved in the order made.
     */
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Runs [action] on the app off the main thread, then loads the screens again. */
    fun change(action: (Skvaller) -> Unit) {
        io.launch {
            runCatching { action(skvaller) }
            bump()
        }
    }

    /** The shared settings: `null` until [loadSettings], which the app's screen waits for. */
    var settings: AppSettings? by mutableStateOf(null)
        private set

    /** Reads the settings: call it off the main thread. */
    fun loadSettings() {
        val loaded = skvaller.settings()
        Snapshot.withMutableSnapshot {
            settings = loaded
            useSettings()
        }
    }

    /** Shows [settings] at once and saves them. */
    fun save(settings: AppSettings) {
        this.settings = settings
        useSettings()
        io.launch { runCatching { skvaller.setSettings(settings) } }
    }

    /**
     * Applies the settings' language, clock and date format, with the system's language,
     * clock and region as they are now.
     */
    fun useSettings() {
        val s = settings ?: return
        I18n.use(s.language)
        Dates.use(context, s.clock, s.dateFormat)
    }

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

    /** Article thumbnails by account and article, decoded, up to [THUMBNAIL_BYTES] of them. */
    private val thumbnails = object : LruCache<String, ImageBitmap>(THUMBNAIL_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    /** The article's thumbnail, if it is decoded already. */
    fun cachedThumbnail(accountId: String, articleId: String, width: Int, height: Int): ImageBitmap? =
        thumbnails.get("$accountId/$articleId/${width}x$height")

    /**
     * The article's thumbnail for a box [width] by [height] pixels, read from the cache and
     * decoded no larger than it needs to cover the box: call it off the main thread.
     */
    fun thumbnail(accountId: String, articleId: String, width: Int, height: Int): ImageBitmap? {
        cachedThumbnail(accountId, articleId, width, height)?.let { return it }
        val bitmap = runCatching {
            val bytes = skvaller.thumbnail(accountId, articleId) ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            // Halved while a half still covers the box, as BitmapFactory samples.
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
        }.getOrNull() ?: return null
        thumbnails.put("$accountId/$articleId/${width}x$height", bitmap)
        return bitmap
    }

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
        /** What the decoded thumbnails may take: a few screens of them. */
        const val THUMBNAIL_BYTES = 32 * 1024 * 1024
    }
}
