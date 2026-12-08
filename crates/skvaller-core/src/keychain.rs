//! The access token lives in the OS keychain. The password is never stored.
//!
//! These calls block, and can wait for the user to unlock the keychain. Call them from a
//! blocking thread (`spawn_blocking`), never on the async runtime. On Linux without a
//! running Secret Service they return [`Error::Keychain`].
//!
//! [`Error::Keychain`]: crate::Error::Keychain

use keyring_core::{Entry, Error as KeyringError};

use crate::Result;

/// The app's bundle identifier. Keep it unchanged: saved tokens are stored under it. The
/// folders are named `Skvaller` instead (`Dirs::system` in `skvaller-app`).
pub const KEYCHAIN_SERVICE: &str = "io.github.skvallerapp.Skvaller";

/// Saves the access token in the OS keychain.
///
/// `account` identifies the sign-in, such as
/// `"carl@https://rss.example.com/api/greader.php"`.
///
/// # Errors
///
/// Returns `Error::Keychain` if the OS keychain refuses or can't be reached.
pub fn save_token(account: &str, token: &str) -> Result<()> {
    Ok(entry(account)?.set_password(token)?)
}

/// The access token saved for `account`, if any.
///
/// # Errors
///
/// Returns `Error::Keychain` if the OS keychain refuses or can't be reached. A missing
/// token is `Ok(None)`.
pub fn load_token(account: &str) -> Result<Option<String>> {
    match entry(account)?.get_password() {
        Ok(token) => Ok(Some(token)),
        Err(KeyringError::NoEntry) => Ok(None),
        Err(e) => Err(e.into()),
    }
}

/// Deletes the access token saved for `account`.
///
/// # Errors
///
/// Returns `Error::Keychain` if the OS keychain refuses or can't be reached. A missing
/// token is not an error.
pub fn delete_token(account: &str) -> Result<()> {
    match entry(account)?.delete_credential() {
        Ok(()) | Err(KeyringError::NoEntry) => Ok(()),
        Err(e) => Err(e.into()),
    }
}

/// The keychain entry for `account`, in keyring-core's store. On the desktop, keyring sets
/// up the system's keychain as that store on first use. Android has no store keyring knows,
/// and its `Entry` refuses there whatever the store: `skvaller-ffi` sets the Android
/// Keystore as the store at launch.
fn entry(account: &str) -> Result<Entry> {
    #[cfg(not(target_os = "android"))]
    if keyring::Entry::store_status().is_err() {
        return Err(KeyringError::NoDefaultStore.into());
    }
    Ok(Entry::new(KEYCHAIN_SERVICE, account)?)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_keychain_service_keeps_its_name() {
        // Changing it loses existing accounts: their tokens are saved under this name.
        assert_eq!(KEYCHAIN_SERVICE, "io.github.skvallerapp.Skvaller");
    }
}
