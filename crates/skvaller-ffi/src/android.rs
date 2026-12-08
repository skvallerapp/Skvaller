//! What only Android needs: the JVM handles for the certificate verifier.

use jni::EnvUnowned;
use jni::errors::ThrowRuntimeExAndDefault;
use jni::jni_mangle;
use jni::objects::{JClass, JObject};

/// Gives the certificate verifier reqwest uses the app's `Context`, so it can ask
/// Android's trust store. `Native.initTls` calls it once, before any request.
#[jni_mangle("io.github.skvallerapp.skvaller.Native")]
pub fn init_tls<'caller>(
    mut env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    context: JObject<'caller>,
) {
    env.with_env(|env| rustls_platform_verifier::android::init_with_env(env, context))
        .resolve::<ThrowRuntimeExAndDefault>();
}

/// Makes the Android keystore the store the `keychain` module's tokens go in: Android has
/// no default one. Needs `Keyring.initializeNdkContext` to have run.
pub fn use_keystore() -> crate::Result<()> {
    let store = android_native_keyring_store::Store::new()
        .map_err(|e| crate::SkvallerError::Failed(e.to_string()))?;
    keyring_core::set_default_store(store);
    Ok(())
}
