package io.github.skvallerapp.skvaller

import android.content.Context

/** The Rust library's own JNI entry points, beside its UniFFI bindings. */
object Native {
    init {
        System.loadLibrary("skvaller_ffi")
    }

    /** Lets the Rust certificate verifier ask Android's trust store. Once, before any request. */
    @JvmStatic
    external fun initTls(context: Context)
}
