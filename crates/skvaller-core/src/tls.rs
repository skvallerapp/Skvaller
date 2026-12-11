//! The HTTP clients' TLS: reqwest's default, but on Android at most [`PARALLEL_CHECKS`]
//! certificate checks at a time.
//!
//! On Android, certificates are checked by the platform's verifier, through the JVM
//! (`rustls_platform_verifier`, as reqwest does by default). When it can't get a
//! certificate's OCSP status, Java's revocation checker downloads and parses the issuer's
//! whole CRL in the app's Java heap: a few megabytes each, against a heap that may be
//! capped at 48 MB. A sync reaches feeds', icons' and thumbnails' hosts at once, and
//! enough of those checks together ran the app out of memory.

/// A client builder with the platform's TLS, as every client in this crate starts.
pub(crate) fn client() -> reqwest::ClientBuilder {
    let builder = reqwest::Client::builder();
    #[cfg(target_os = "android")]
    let builder = android::limit_checks(builder);
    builder
}

#[cfg(target_os = "android")]
mod android {
    use std::sync::{Arc, Condvar, Mutex, PoisonError};

    use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
    use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
    use rustls::{DigitallySignedStruct, SignatureScheme};
    use rustls_platform_verifier::Verifier;
    use tokio::runtime::RuntimeFlavor;

    /// Certificate checks at a time, across every client.
    const PARALLEL_CHECKS: usize = 2;

    static RUNNING: Mutex<usize> = Mutex::new(0);
    static FINISHED: Condvar = Condvar::new();

    /// `builder` with reqwest's own TLS setup, its verifier behind the limit. Unchanged
    /// if the verifier can't be made, as reqwest then fails to build the client itself.
    pub(super) fn limit_checks(builder: reqwest::ClientBuilder) -> reqwest::ClientBuilder {
        let provider = rustls::crypto::CryptoProvider::get_default()
            .cloned()
            .unwrap_or_else(|| Arc::new(rustls::crypto::aws_lc_rs::default_provider()));
        let Ok(verifier) = Verifier::new(Arc::clone(&provider)) else {
            return builder;
        };
        let Ok(config) = rustls::ClientConfig::builder_with_provider(provider)
            .with_safe_default_protocol_versions()
        else {
            return builder;
        };
        let mut config = config
            .dangerous()
            .with_custom_certificate_verifier(Arc::new(Limited(verifier)))
            .with_no_client_auth();
        config.alpn_protocols = vec![b"h2".to_vec(), b"http/1.1".to_vec()];
        builder.tls_backend_preconfigured(config)
    }

    /// The platform's verifier, its certificate checks [`PARALLEL_CHECKS`] at a time.
    #[derive(Debug)]
    struct Limited(Verifier);

    /// A running check, counted until dropped.
    struct Slot;

    impl Slot {
        /// Waits for a free slot, blocking the thread as the check itself does. On a
        /// runtime's worker, through `block_in_place`, so the worker's other tasks move
        /// to another thread meanwhile: else a sync's waiting checks could hold every
        /// worker, stalling the runtime.
        fn take() -> Self {
            let wait = || {
                let running = RUNNING.lock().unwrap_or_else(PoisonError::into_inner);
                let mut running = FINISHED
                    .wait_while(running, |n| *n >= PARALLEL_CHECKS)
                    .unwrap_or_else(PoisonError::into_inner);
                *running += 1;
            };
            // `block_in_place` panics on a current-thread runtime.
            match tokio::runtime::Handle::try_current() {
                Ok(handle) if handle.runtime_flavor() == RuntimeFlavor::MultiThread => {
                    tokio::task::block_in_place(wait);
                }
                _ => wait(),
            }
            Slot
        }
    }

    impl Drop for Slot {
        fn drop(&mut self) {
            *RUNNING.lock().unwrap_or_else(PoisonError::into_inner) -= 1;
            FINISHED.notify_one();
        }
    }

    impl ServerCertVerifier for Limited {
        fn verify_server_cert(
            &self,
            end_entity: &CertificateDer<'_>,
            intermediates: &[CertificateDer<'_>],
            server_name: &ServerName<'_>,
            ocsp_response: &[u8],
            now: UnixTime,
        ) -> Result<ServerCertVerified, rustls::Error> {
            let _slot = Slot::take();
            self.0
                .verify_server_cert(end_entity, intermediates, server_name, ocsp_response, now)
        }

        fn verify_tls12_signature(
            &self,
            message: &[u8],
            cert: &CertificateDer<'_>,
            dss: &DigitallySignedStruct,
        ) -> Result<HandshakeSignatureValid, rustls::Error> {
            self.0.verify_tls12_signature(message, cert, dss)
        }

        fn verify_tls13_signature(
            &self,
            message: &[u8],
            cert: &CertificateDer<'_>,
            dss: &DigitallySignedStruct,
        ) -> Result<HandshakeSignatureValid, rustls::Error> {
            self.0.verify_tls13_signature(message, cert, dss)
        }

        fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
            self.0.supported_verify_schemes()
        }
    }
}
