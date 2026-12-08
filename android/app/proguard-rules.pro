# Code that only reflection or JNI reaches, which R8 can't see.

# JNA reads the UniFFI bindings' structures and callbacks by reflection, and its own
# classes from its native library.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn java.awt.**
-keep class uniffi.** { *; }

# rustls-platform-verifier calls its Kotlin verifier from Rust, through JNI.
-keep, includedescriptorclasses class org.rustls.platformverifier.** { *; }
