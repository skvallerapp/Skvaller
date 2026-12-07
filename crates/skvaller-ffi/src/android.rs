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
