package io.crates.keyring

import android.content.Context

/**
 * The JNI entry point of `android-native-keyring-store`, linked into the Rust library:
 * its package and name are the crate's. It gives the keystore the app's Context.
 */
class Keyring {
    companion object {
        external fun initializeNdkContext(context: Context)
    }
}
