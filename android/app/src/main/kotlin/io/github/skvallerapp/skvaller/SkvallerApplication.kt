package io.github.skvallerapp.skvaller

import android.app.Application
import uniffi.skvaller_ffi.Skvaller

class SkvallerApplication : Application() {
    /** The app, opened on first use: call it off the main thread. */
    val skvaller: Skvaller by lazy {
        // Synthetic articles on first launch, to test the list at 5,000 items.
        Skvaller.open(
            dataDir = filesDir.resolve("data").path,
            configDir = filesDir.resolve("config").path,
            seed = 5000u,
        )
    }

    override fun onCreate() {
        super.onCreate()
        Native.initTls(this)
    }
}
