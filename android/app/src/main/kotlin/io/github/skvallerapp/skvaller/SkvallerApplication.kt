package io.github.skvallerapp.skvaller

import android.app.Application
import io.crates.keyring.Keyring

class SkvallerApplication : Application() {
    lateinit var store: Store
        private set

    override fun onCreate() {
        super.onCreate()
        // Loads the Rust library, then hands the certificate verifier and the keystore
        // the Context, before the app opens.
        Native.initTls(this)
        Keyring.initializeNdkContext(applicationContext)
        I18n.load(this)
        store = Store(this)
        SyncWorker.schedule(this)
    }
}
