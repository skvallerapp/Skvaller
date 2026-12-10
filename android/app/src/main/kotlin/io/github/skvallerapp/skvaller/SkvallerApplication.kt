package io.github.skvallerapp.skvaller

import android.app.Application
import io.crates.keyring.Keyring
import uniffi.skvaller_ffi.Clock
import uniffi.skvaller_ffi.DateFormat

class SkvallerApplication : Application() {
    lateinit var store: Store
        private set

    override fun onCreate() {
        super.onCreate()
        // Loads the Rust library, then hands the certificate verifier and the keystore
        // the Context, before the app opens.
        Native.initTls(this)
        Keyring.initializeNdkContext(applicationContext)
        I18n.init(this)
        // The system's clock until the settings say otherwise.
        Dates.use(this, Clock.SYSTEM, DateFormat.SYSTEM)
        store = Store(this)
        SyncWorker.schedule(this)
    }
}
