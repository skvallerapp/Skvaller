//! Skvaller's app layer for the Android app, through `UniFFI`: a thin mirror of
//! [`skvaller_app::App`], with no logic of its own.
//!
//! [`Skvaller`] owns the app and the Tokio runtime its syncs run on. Its reads come from
//! the cache, as the desktop's do, but may still touch the disk: Kotlin calls them off
//! the main thread. The ones that may wait for the network block, and say so.

use std::path::PathBuf;
use std::sync::Arc;

use skvaller_app::{App, Dirs};
use skvaller_core::{Scope, Selection, View};
use tokio::sync::broadcast::error::RecvError;

#[cfg(target_os = "android")]
mod android;

uniffi::setup_scaffolding!();

/// Why a call failed, worded for the user. Flat: Kotlin gets only the text, as the
/// exception's message.
#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum SkvallerError {
    #[error("{0}")]
    Failed(String),
}

impl From<skvaller_app::Error> for SkvallerError {
    fn from(e: skvaller_app::Error) -> Self {
        Self::Failed(e.to_string())
    }
}

type Result<T> = std::result::Result<T, SkvallerError>;

/// An account, as the accounts screen lists it.
#[derive(Debug, uniffi::Record)]
pub struct AccountRow {
    pub id: String,
    pub name: String,
    pub unread: i64,
    /// When the last sync finished, in Unix milliseconds.
    pub last_sync: Option<i64>,
    /// Why the last sync failed.
    pub error: Option<String>,
}

/// An article, as the list shows it.
#[derive(Debug, uniffi::Record)]
pub struct ArticleRow {
    pub id: String,
    pub feed_title: String,
    pub title: String,
    /// Unix milliseconds.
    pub published: i64,
    pub read: bool,
    pub starred: bool,
}

/// Which articles a list shows.
#[derive(Clone, Copy, Debug, uniffi::Enum)]
pub enum Filter {
    Unread,
    Starred,
    All,
}

impl From<Filter> for View {
    fn from(filter: Filter) -> Self {
        match filter {
            Filter::Unread => Self::Unread,
            Filter::Starred => Self::Starred,
            Filter::All => Self::All,
        }
    }
}

/// Hears each change to a cache, as `App::changes` tells it.
#[uniffi::export(with_foreign)]
pub trait ChangeListener: Send + Sync {
    /// The account whose cache changed, or `None` when some changes may have been
    /// missed: then every account's may have.
    fn on_change(&self, account_id: Option<String>);
}

/// The app, with its accounts' caches and background sync.
#[derive(Debug, uniffi::Object)]
pub struct Skvaller {
    app: Arc<App>,
    runtime: tokio::runtime::Runtime,
}

#[uniffi::export]
impl Skvaller {
    /// Loads the app from `config.json` in `config_dir` and the caches in `data_dir`, and
    /// starts the background sync. With no account yet and `seed` above 0, it first adds
    /// a local account with `seed` synthetic articles, for testing the list.
    ///
    /// # Errors
    ///
    /// As `App::load`, and when the runtime can't start.
    #[uniffi::constructor]
    pub fn open(data_dir: String, config_dir: String, seed: u32) -> Result<Arc<Self>> {
        let dirs = Dirs::new(PathBuf::from(data_dir), PathBuf::from(config_dir));
        let mut app = App::load(&dirs)?;
        if seed > 0 && app.accounts().is_empty() {
            // `seed_local` runs with no app loaded on the same folders.
            drop(app);
            skvaller_app::seed_local(&dirs, seed as usize)?;
            app = App::load(&dirs)?;
        }
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .enable_all()
            .build()
            .map_err(|e| SkvallerError::Failed(e.to_string()))?;
        let app = Arc::new(app);
        let entered = runtime.enter();
        app.start_sync();
        drop(entered);
        Ok(Arc::new(Self { app, runtime }))
    }

    /// Every account, with its unread count and last sync.
    #[must_use]
    pub fn accounts(&self) -> Vec<AccountRow> {
        self.app
            .accounts()
            .into_iter()
            .map(|account| {
                let status = self.app.status(&account.id).unwrap_or_default();
                AccountRow {
                    unread: self.app.unread_total(&account.id).unwrap_or(0),
                    id: account.id,
                    name: account.description,
                    last_sync: status.last_sync,
                    error: status.error,
                }
            })
            .collect()
    }

    /// The account's articles in `filter`, newest first.
    ///
    /// # Errors
    ///
    /// As `App::articles`.
    pub fn articles(&self, account_id: &str, filter: Filter) -> Result<Vec<ArticleRow>> {
        let library = self.app.library(account_id)?;
        let selection = Selection {
            view: filter.into(),
            scope: Scope::All,
        };
        Ok(self
            .app
            .articles(account_id, &selection)?
            .into_iter()
            .map(|a| ArticleRow {
                feed_title: library.feed(&a.feed_id).map_or_default(|f| f.title.clone()),
                id: a.id,
                title: a.title,
                published: a.published,
                read: a.read,
                starred: a.starred,
            })
            .collect())
    }

    /// Marks articles read or unread. Queued for the next sync.
    ///
    /// # Errors
    ///
    /// As `App::set_read`.
    #[expect(clippy::needless_pass_by_value, reason = "UniFFI passes lists owned")]
    pub fn set_read(&self, account_id: &str, ids: Vec<String>, read: bool) -> Result<()> {
        Ok(self.app.set_read(account_id, &ids, read)?)
    }

    /// Adds a local account, or makes the one there is active, and returns its ID.
    ///
    /// # Errors
    ///
    /// As `App::add_local_account`.
    pub fn add_local_account(&self) -> Result<String> {
        Ok(self.app.add_local_account()?)
    }

    /// Subscribes the local account to the feed at `url` and returns the feed's ID.
    /// Blocks while it fetches the feed.
    ///
    /// # Errors
    ///
    /// As `App::add_feed`.
    pub fn add_feed(&self, account_id: &str, url: &str) -> Result<String> {
        Ok(self
            .runtime
            .block_on(self.app.add_feed(account_id, url, None))?)
    }

    /// Syncs the account now and blocks until it's done. A failed sync is no error: its
    /// account row says why.
    ///
    /// # Errors
    ///
    /// As `App::sync_now`.
    pub fn sync_now(&self, account_id: &str) -> Result<()> {
        let done = self.app.sync_now(account_id)?;
        self.runtime.block_on(done);
        Ok(())
    }

    /// Hands `listener` each change to a cache from now on, on a background thread.
    pub fn watch(&self, listener: Arc<dyn ChangeListener>) {
        let mut changes = self.app.changes();
        self.runtime.spawn(async move {
            loop {
                match changes.recv().await {
                    Ok(change) => listener.on_change(Some(change.account_id)),
                    Err(RecvError::Lagged(_)) => listener.on_change(None),
                    Err(RecvError::Closed) => break,
                }
            }
        });
    }
}
