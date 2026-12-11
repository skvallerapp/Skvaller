//! Skvaller's app layer for the Android app, through `UniFFI`: a thin mirror of
//! [`skvaller_app::App`], shaped into what each screen shows.
//!
//! [`Skvaller`] owns the app and the Tokio runtime its syncs run on. Its reads come from
//! the cache, as the desktop's do, but may still touch the disk: Kotlin calls them off
//! the main thread. The ones that may wait for the network block, and say so.

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::Arc;

use skvaller_app::{
    AccountChange, AccountKind, App, Clock, DateFormat, Dirs, Font, FontSize, MarkReadOn,
    SyncSchedule, Theme, ThumbnailSize,
};
use skvaller_core::{ArticleSummary, Scope, Selection, View};
use tokio::sync::broadcast::error::RecvError;

#[cfg(target_os = "android")]
mod android;

uniffi::setup_scaffolding!();

/// The most characters of an article's text a list row previews.
const PREVIEW_CHARS: usize = 240;
/// The largest body the reader's document may load, as Blitz's cap on the desktop.
const MAX_BODY: usize = 32 * 1024 * 1024;

/// Why a call failed, worded for the user. Flat: Kotlin gets the kind and the text, as
/// the exception's message. The kinds are those a screen words in its own way, as the
/// desktop's add-feed form does.
#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum SkvallerError {
    /// The address has no feed, and no link to one.
    #[error("{0}")]
    NoFeed(String),
    /// Not an `http` or `https` address.
    #[error("{0}")]
    BadUrl(String),
    /// The server couldn't be reached.
    #[error("{0}")]
    Network(String),
    /// The server took no user name and password, or no longer takes the token.
    #[error("{0}")]
    Unauthorized(String),
    /// Any other failure.
    #[error("{0}")]
    Failed(String),
}

impl From<skvaller_app::Error> for SkvallerError {
    fn from(e: skvaller_app::Error) -> Self {
        use skvaller_core::Error as Core;
        let text = e.to_string();
        match e {
            skvaller_app::Error::Core(Core::NoFeed) => Self::NoFeed(text),
            skvaller_app::Error::Core(Core::BadUrl) => Self::BadUrl(text),
            skvaller_app::Error::Core(Core::Http(_)) => Self::Network(text),
            skvaller_app::Error::Core(Core::Unauthorized) => Self::Unauthorized(text),
            _ => Self::Failed(text),
        }
    }
}

type Result<T> = std::result::Result<T, SkvallerError>;

/// An account, as the accounts screen lists it.
#[derive(Debug, uniffi::Record)]
#[expect(
    clippy::struct_excessive_bools,
    reason = "the sync status's flags, as Kotlin reads them"
)]
pub struct AccountRow {
    pub id: String,
    pub name: String,
    /// Feeds fetched on this device, rather than a sync service.
    pub local: bool,
    /// A sync account's API address and user name, to sign in to it again.
    pub server: Option<String>,
    pub username: Option<String>,
    pub unread: i64,
    pub syncing: bool,
    /// When the last sync finished, in Unix milliseconds.
    pub last_sync: Option<i64>,
    /// Why the last sync failed.
    pub error: Option<String>,
    /// The server rejected the token: the user has to sign in again.
    pub unauthorized: bool,
    /// A sync found the cache damaged.
    pub cache_broken: bool,
}

/// The shared settings the Android app offers.
#[derive(Clone, Debug, uniffi::Record)]
pub struct AppSettings {
    pub theme: Theme,
    pub mark_read_on: MarkReadOn,
    /// Ask before marking every article in a list as read.
    pub confirm_mark_all_read: bool,
    pub ui_font: Font,
    /// The article's headline, with its date and source.
    pub headline_font: Font,
    /// The article's body text.
    pub article_font: Font,
    pub font_size: FontSize,
    pub clock: Clock,
    pub date_format: DateFormat,
    /// The UI's language, as a BCP 47 tag such as `sv`; `None` follows the system.
    pub language: Option<String>,
    /// How large the list shows thumbnails; `None` stops fetching them.
    pub thumbnail_size: ThumbnailSize,
}

#[uniffi::remote(Enum)]
pub enum ThumbnailSize {
    None,
    Small,
    Medium,
    Large,
}

#[uniffi::remote(Enum)]
pub enum Font {
    Inter,
    Geist,
    System,
    SourceSerif,
    Literata,
    Serif,
}

#[uniffi::remote(Enum)]
pub enum FontSize {
    Xxxs,
    Xxs,
    Xs,
    S,
    M,
    L,
    Xl,
    Xxl,
    Xxxl,
}

#[uniffi::remote(Enum)]
pub enum Clock {
    System,
    H24,
    H12,
}

#[uniffi::remote(Enum)]
pub enum DateFormat {
    System,
    DayMonth,
    MonthDay,
    Iso,
}

#[uniffi::remote(Enum)]
pub enum Theme {
    System,
    Light,
    Dark,
    Espresso,
}

#[uniffi::remote(Enum)]
pub enum MarkReadOn {
    Open,
    Delay,
    Manual,
}

#[uniffi::remote(Enum)]
pub enum SyncSchedule {
    Manual,
    OnStart,
    Every(u32),
}

#[uniffi::remote(Record)]
pub struct AccountChange {
    #[uniffi(default = None)]
    pub description: Option<String>,
    #[uniffi(default = None)]
    pub sync: Option<SyncSchedule>,
    #[uniffi(default = None)]
    pub keep_read_days: Option<u32>,
    #[uniffi(default = None)]
    pub keep_unread_days: Option<u32>,
    #[uniffi(default = None)]
    pub sync_on_wake: Option<bool>,
}

/// An account's own settings, as its settings screen shows them.
#[derive(Debug, uniffi::Record)]
pub struct AccountSettings {
    pub name: String,
    /// The sync service's address; none for a local account, which fetches feeds itself.
    pub server: Option<String>,
    pub sync: SyncSchedule,
    /// How long read, unstarred articles stay, in days.
    pub keep_read_days: u32,
    /// How long unread, unstarred articles stay, in days; 0 keeps them. Only a local
    /// account's.
    pub keep_unread_days: u32,
}

/// Which articles a screen shows: the bottom bar's choice.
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

/// The folder a feed is added to.
#[derive(Debug, uniffi::Enum)]
pub enum FeedFolder {
    None,
    Existing {
        id: String,
    },
    /// A folder with this title, made for it.
    New {
        title: String,
    },
}

/// Which articles a list holds.
#[derive(Clone, Debug, uniffi::Enum)]
pub enum ListScope {
    All,
    Folder { id: String },
    Feed { id: String },
}

impl From<ListScope> for Scope {
    fn from(scope: ListScope) -> Self {
        match scope {
            ListScope::All => Self::All,
            ListScope::Folder { id } => Self::Folder { id },
            ListScope::Feed { id } => Self::Feed { id },
        }
    }
}

/// A feed, as an account's screen lists it.
#[derive(Debug, uniffi::Record)]
pub struct FeedRow {
    pub id: String,
    pub title: String,
    /// The favicon as a `data:` URL.
    pub icon: Option<String>,
    /// Its articles in the filter; unread ones in All.
    pub count: i64,
    /// Its articles open in Reader View.
    pub reader_view: bool,
}

/// A folder and its feeds shown in the filter.
#[derive(Debug, uniffi::Record)]
pub struct FolderRow {
    pub id: String,
    pub title: String,
    pub count: i64,
    pub feeds: Vec<FeedRow>,
}

/// An account's folders and feeds as its screen shows them in a filter.
///
/// As the desktop's sidebar: All shows every subscribed feed, Unread and Starred only
/// those with articles in it. Folders first, then the feeds in none, each A–Z.
#[derive(Debug, uniffi::Record)]
pub struct LibraryView {
    pub folders: Vec<FolderRow>,
    pub feeds: Vec<FeedRow>,
    /// Every article in the filter; unread ones in All.
    pub total: i64,
}

/// An article, as the list shows it.
#[derive(Debug, uniffi::Record)]
pub struct ArticleRow {
    pub id: String,
    pub feed_id: String,
    pub feed_title: String,
    pub title: String,
    /// Unix milliseconds.
    pub published: i64,
    pub read: bool,
    pub starred: bool,
    /// A thumbnail is cached: [`Skvaller::thumbnail`] has it.
    pub thumbnail: bool,
}

/// An article opened in the reader.
#[derive(Debug, uniffi::Record)]
pub struct ArticleView {
    pub id: String,
    pub feed_title: String,
    pub title: String,
    pub author: String,
    /// Its web page.
    pub url: String,
    /// Unix milliseconds.
    pub published: i64,
    pub read: bool,
    pub starred: bool,
    /// Its feed's articles open in Reader View.
    pub reader_view: bool,
    /// The body, made safe by `ready_article`: no scripts, absolute https URLs. Still to be
    /// shown with scripts off and every request loaded through [`Skvaller::fetch`].
    pub html: String,
}

/// What importing an OPML file did.
#[derive(Debug, uniffi::Record)]
pub struct Imported {
    pub added: u64,
    /// Feeds subscribed to already, or with an address that isn't http(s).
    pub skipped: u64,
}

/// An account's subscriptions as OPML.
#[derive(Debug, uniffi::Record)]
pub struct Exported {
    pub xml: String,
    /// A file name to suggest for it.
    pub name: String,
}

/// The largest OPML file [`Skvaller::import_opml`] takes: read no more than one byte
/// past it, so a larger one is told apart without reading it all.
#[uniffi::export]
#[must_use]
pub fn max_opml_bytes() -> u64 {
    skvaller_app::MAX_OPML_BYTES
}

/// A server address as typed, as `skvaller_app::server_url` completes it.
#[uniffi::export]
#[must_use]
pub fn server_url(typed: &str, freshrss: bool) -> String {
    skvaller_app::server_url(typed, freshrss)
}

/// A response for the reader's document.
#[derive(Debug, uniffi::Record)]
pub struct Fetched {
    /// The `Content-Type`, as the server sent it.
    pub content_type: Option<String>,
    pub body: Vec<u8>,
}

/// Hears each change to a cache, as `App::changes` tells it, and to a sync's status.
#[uniffi::export(with_foreign)]
pub trait ChangeListener: Send + Sync {
    /// The account whose cache changed, or `None` when some changes may have been
    /// missed: then every account's may have.
    fn on_change(&self, account_id: Option<String>);
    /// The account's sync started or ended.
    fn on_status(&self, account_id: String);
}

/// The app, with its accounts' caches and background sync.
#[derive(Debug, uniffi::Object)]
pub struct Skvaller {
    app: Arc<App>,
    runtime: tokio::runtime::Runtime,
    net: skvaller_core::ArticleNet,
}

#[uniffi::export]
impl Skvaller {
    /// Loads the app from `config.json` in `config_dir` and the caches in `data_dir`,
    /// ready to sync when asked; [`Skvaller::start_sync`] starts the background sync.
    /// With no account yet and `seed` above 0, it first adds a local account with `seed`
    /// synthetic articles, for testing the list.
    ///
    /// # Errors
    ///
    /// As `App::load`, and when the runtime, the keychain or the HTTP client can't start.
    #[uniffi::constructor]
    pub fn open(data_dir: String, config_dir: String, seed: u32) -> Result<Arc<Self>> {
        #[cfg(target_os = "android")]
        android::use_keystore()?;
        let dirs = Dirs::new(PathBuf::from(data_dir), PathBuf::from(config_dir));
        let mut app = App::load(&dirs)?;
        if seed > 0 && app.accounts().is_empty() {
            // `seed_local` runs with no app loaded on the same folders.
            drop(app);
            skvaller_app::seed_local(&dirs, seed as usize)?;
            app = App::load(&dirs)?;
        }
        let failed = |e: &dyn std::fmt::Display| SkvallerError::Failed(e.to_string());
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .enable_all()
            .build()
            .map_err(|e| failed(&e))?;
        let net = skvaller_core::ArticleNet::new().map_err(|e| failed(&e))?;
        let app = Arc::new(app);
        let entered = runtime.enter();
        app.use_sync_runtime();
        drop(entered);
        Ok(Arc::new(Self { app, runtime, net }))
    }

    /// Starts every account's background sync, the sync on start among them: when the
    /// app is opened, not when background work opens it. Once: a second call does
    /// nothing.
    pub fn start_sync(&self) {
        let _entered = self.runtime.enter();
        self.app.start_sync();
    }

    /// Every account, with its unread count and sync status.
    #[must_use]
    pub fn accounts(&self) -> Vec<AccountRow> {
        self.app
            .accounts()
            .into_iter()
            .map(|account| {
                let status = self.app.status(&account.id).unwrap_or_default();
                let (server, username) = match account.kind {
                    AccountKind::Greader { server, username } => (Some(server), Some(username)),
                    AccountKind::Local => (None, None),
                };
                AccountRow {
                    unread: self.app.unread_total(&account.id).unwrap_or(0),
                    local: server.is_none(),
                    server,
                    username,
                    id: account.id,
                    name: account.description,
                    syncing: status.syncing,
                    last_sync: status.last_sync,
                    error: status.error,
                    unauthorized: status.unauthorized,
                    cache_broken: status.cache_broken,
                }
            })
            .collect()
    }

    /// The account's folders and feeds shown in `filter`.
    ///
    /// # Errors
    ///
    /// As `App::library`.
    pub fn library(&self, account_id: &str, filter: Filter) -> Result<LibraryView> {
        let lib = self.app.library(account_id)?;
        let counts = match filter {
            Filter::Starred => &lib.counts.starred_by_feed,
            Filter::Unread | Filter::All => &lib.counts.unread_by_feed,
        };
        let mut by_folder: HashMap<Option<&str>, Vec<FeedRow>> = HashMap::new();
        for feed in lib.feeds.iter().filter(|f| f.subscribed) {
            let count = counts.get(&feed.id).copied().unwrap_or(0);
            if matches!(filter, Filter::All) || count > 0 {
                by_folder
                    .entry(feed.folder_id.as_deref())
                    .or_default()
                    .push(FeedRow {
                        id: feed.id.clone(),
                        title: feed.title.clone(),
                        icon: feed.icon.clone(),
                        count,
                        reader_view: feed.reader_view,
                    });
            }
        }
        let folders = lib
            .folders
            .iter()
            .filter_map(|folder| {
                let feeds = by_folder.remove(&Some(folder.id.as_str()))?;
                Some(FolderRow {
                    id: folder.id.clone(),
                    title: folder.title.clone(),
                    count: feeds.iter().map(|f| f.count).sum(),
                    feeds,
                })
            })
            .collect::<Vec<_>>();
        let feeds = by_folder.remove(&None).unwrap_or_default();
        // Feeds in a folder the library lacks are left out, as the desktop's sidebar does.
        let total = folders.iter().map(|f| f.count).sum::<i64>()
            + feeds.iter().map(|f| f.count).sum::<i64>();
        Ok(LibraryView {
            folders,
            feeds,
            total,
        })
    }

    /// The account's articles in `filter` and `scope`, newest first.
    ///
    /// # Errors
    ///
    /// As `App::articles`.
    pub fn articles(
        &self,
        account_id: &str,
        filter: Filter,
        scope: ListScope,
    ) -> Result<Vec<ArticleRow>> {
        let selection = Selection {
            view: filter.into(),
            scope: scope.into(),
        };
        self.rows(account_id, self.app.articles(account_id, &selection)?)
    }

    /// The account's articles in `filter` and `scope` that match `query`, newest first.
    ///
    /// # Errors
    ///
    /// As `App::search`.
    pub fn search(
        &self,
        account_id: &str,
        filter: Filter,
        scope: ListScope,
        query: &str,
    ) -> Result<Vec<ArticleRow>> {
        let selection = Selection {
            view: filter.into(),
            scope: scope.into(),
        };
        self.rows(account_id, self.app.search(account_id, &selection, query)?)
    }

    /// The start of the article's text, for its row: empty without any.
    ///
    /// # Errors
    ///
    /// As `App::article_html`.
    pub fn preview(&self, account_id: &str, article_id: &str) -> Result<String> {
        Ok(self
            .app
            .article_html(account_id, article_id)?
            .map_or_default(|html| skvaller_core::preview(&html, PREVIEW_CHARS)))
    }

    /// The article for the reader, its HTML made safe, if it is cached.
    ///
    /// # Errors
    ///
    /// As `App::article`.
    pub fn article(&self, account_id: &str, article_id: &str) -> Result<Option<ArticleView>> {
        let Some(a) = self.app.article(account_id, article_id)? else {
            return Ok(None);
        };
        let html = self
            .app
            .article_html(account_id, article_id)?
            .unwrap_or_default();
        let library = self.app.library(account_id)?;
        let feed = library.feed(&a.feed_id);
        Ok(Some(ArticleView {
            html: skvaller_core::ready_article(&html, &a.url),
            feed_title: feed.map_or_default(|f| f.title.clone()),
            reader_view: feed.is_some_and(|f| f.reader_view),
            id: a.id,
            title: a.title,
            author: a.author,
            url: a.url,
            published: a.published,
            read: a.read,
            starred: a.starred,
        }))
    }

    /// The article's Reader View, made safe as [`ArticleView::html`] is: the text of its
    /// web page, from the cache or else fetched. `None` when the page has nothing
    /// readable, or was given up on and `retry` is false. Blocks on the network.
    ///
    /// # Errors
    ///
    /// As `App::full_text`.
    pub fn full_text(
        &self,
        account_id: &str,
        article_id: &str,
        retry: bool,
    ) -> Result<Option<String>> {
        let Some(a) = self.app.article(account_id, article_id)? else {
            return Ok(None);
        };
        let html = self
            .runtime
            .block_on(self.app.full_text(account_id, article_id, retry))?;
        Ok(html.map(|html| skvaller_core::ready_article(&html, &a.url)))
    }

    /// The article's cached thumbnail, a JPEG, if it has one.
    ///
    /// # Errors
    ///
    /// As `App::thumbnail`.
    pub fn thumbnail(&self, account_id: &str, article_id: &str) -> Result<Option<Vec<u8>>> {
        Ok(self.app.thumbnail(account_id, article_id)?)
    }

    /// Adds the feeds of an OPML file, its bytes, to the local account, then syncs it.
    ///
    /// # Errors
    ///
    /// As `App::import_opml_bytes`.
    #[expect(clippy::needless_pass_by_value, reason = "UniFFI passes bytes owned")]
    pub fn import_opml(&self, account_id: &str, opml: Vec<u8>) -> Result<Imported> {
        let report = self.app.import_opml_bytes(account_id, &opml)?;
        Ok(Imported {
            added: report.added as u64,
            skipped: report.skipped as u64,
        })
    }

    /// The account's subscriptions as OPML.
    ///
    /// # Errors
    ///
    /// As `App::export_opml`.
    pub fn export_opml(&self, account_id: &str) -> Result<Exported> {
        let (xml, name) = self.app.export_opml(account_id)?;
        Ok(Exported { xml, name })
    }

    /// Opens the feed's articles in Reader View from now on, or stops.
    ///
    /// # Errors
    ///
    /// As `App::set_feed_reader_view`.
    pub fn set_feed_reader_view(&self, account_id: &str, feed_id: &str, on: bool) -> Result<()> {
        Ok(self.app.set_feed_reader_view(account_id, feed_id, on)?)
    }

    /// Loads `url` for the reader's document, as the desktop's request filter does:
    /// only public addresses, checked again after DNS and on every redirect, and bodies
    /// up to 32 MiB. `None` for anything refused or failed. Blocks on the network.
    #[must_use]
    pub fn fetch(&self, url: &str) -> Option<Fetched> {
        let url: reqwest::Url = url.parse().ok()?;
        if !self.net.allows(&url) || url.scheme() == "data" {
            return None;
        }
        let client = self.net.client();
        self.runtime.block_on(async move {
            let mut response = client.get(url).send().await.ok()?.error_for_status().ok()?;
            let content_type = response
                .headers()
                .get(reqwest::header::CONTENT_TYPE)
                .and_then(|v| v.to_str().ok())
                .map(str::to_owned);
            let mut body = Vec::new();
            while let Some(chunk) = response.chunk().await.ok()? {
                if body.len() + chunk.len() > MAX_BODY {
                    return None;
                }
                body.extend_from_slice(&chunk);
            }
            Some(Fetched { content_type, body })
        })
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

    /// Stars or unstars articles. Queued for the next sync.
    ///
    /// # Errors
    ///
    /// As `App::set_starred`.
    #[expect(clippy::needless_pass_by_value, reason = "UniFFI passes lists owned")]
    pub fn set_starred(&self, account_id: &str, ids: Vec<String>, starred: bool) -> Result<()> {
        Ok(self.app.set_starred(account_id, &ids, starred)?)
    }

    /// Marks every article of a list read. Queued for the next sync.
    ///
    /// # Errors
    ///
    /// As `App::mark_all_read`.
    #[expect(clippy::needless_pass_by_value, reason = "UniFFI passes lists owned")]
    pub fn mark_all_read(&self, account_id: &str, ids: Vec<String>) -> Result<()> {
        Ok(self.app.mark_all_read(account_id, &ids)?)
    }

    /// The shared settings the app offers.
    #[must_use]
    pub fn settings(&self) -> AppSettings {
        let s = self.app.settings();
        AppSettings {
            theme: s.theme,
            mark_read_on: s.mark_read_on,
            confirm_mark_all_read: s.confirm_mark_all_read,
            ui_font: s.ui_font,
            headline_font: s.headline_font,
            article_font: s.article_font,
            font_size: s.font_size,
            clock: s.clock,
            date_format: s.date_format,
            language: s.language,
            thumbnail_size: s.thumbnail_size,
        }
    }

    /// Saves `settings`, leaving the rest of the shared settings as they are.
    ///
    /// # Errors
    ///
    /// As `App::change_settings`.
    pub fn set_settings(&self, settings: AppSettings) -> Result<()> {
        Ok(self.app.change_settings(|s| {
            s.theme = settings.theme;
            s.mark_read_on = settings.mark_read_on;
            s.confirm_mark_all_read = settings.confirm_mark_all_read;
            s.ui_font = settings.ui_font;
            s.headline_font = settings.headline_font;
            s.article_font = settings.article_font;
            s.font_size = settings.font_size;
            s.clock = settings.clock;
            s.date_format = settings.date_format;
            s.language = settings.language;
            s.thumbnail_size = settings.thumbnail_size;
        })?)
    }

    /// The account's own settings.
    ///
    /// # Errors
    ///
    /// [`SkvallerError::Failed`] when there is no such account.
    pub fn account_settings(&self, account_id: &str) -> Result<AccountSettings> {
        let account = self
            .app
            .account(account_id)
            .ok_or_else(|| SkvallerError::from(skvaller_app::Error::NoAccount))?;
        let server = match &account.kind {
            AccountKind::Greader { server, .. } => Some(server.clone()),
            AccountKind::Local => None,
        };
        Ok(AccountSettings {
            name: account.description,
            server,
            sync: account.sync,
            keep_read_days: account.keep_read_days,
            keep_unread_days: account.keep_unread_days,
        })
    }

    /// Changes the account's name or sync settings; a schedule change reaches its
    /// background sync at once.
    ///
    /// # Errors
    ///
    /// As `App::update_account`.
    #[expect(clippy::needless_pass_by_value, reason = "UniFFI passes records owned")]
    pub fn update_account(&self, account_id: &str, change: AccountChange) -> Result<()> {
        let _entered = self.runtime.enter();
        Ok(self.app.update_account(account_id, &change)?)
    }

    /// Signs in to a Google Reader API server and adds the account, called `name` or
    /// else after its server; returns its ID.
    /// Blocks on the network. Only the token is kept, in the keystore.
    ///
    /// # Errors
    ///
    /// As `App::sign_in`: a wrong user name or password, a bad address, the network.
    #[expect(clippy::needless_pass_by_value, reason = "UniFFI passes options owned")]
    pub fn sign_in(
        &self,
        server: &str,
        username: &str,
        password: &str,
        name: Option<String>,
    ) -> Result<String> {
        Ok(self
            .runtime
            .block_on(self.app.sign_in(server, username, password, name.as_deref()))?)
    }

    /// Adds a local account, or makes the one there is active, and returns its ID.
    ///
    /// # Errors
    ///
    /// As `App::add_local_account`.
    pub fn add_local_account(&self) -> Result<String> {
        Ok(self.app.add_local_account()?)
    }

    /// Removes the account, its cache and its token. Blocks until done.
    ///
    /// # Errors
    ///
    /// As `App::remove_account`.
    pub fn remove_account(&self, account_id: &str) -> Result<()> {
        Ok(self.runtime.block_on(self.app.remove_account(account_id))?)
    }

    /// Subscribes the local account to the feed at `url`, or to the one a web page there
    /// links to, in `folder`, and returns the feed's ID. Blocks while it fetches the feed.
    ///
    /// A new folder is made first, as the desktop's form does, and goes again if adding
    /// the feed fails. One that was there already, with the same title as the cache
    /// matches it, is the user's, and stays.
    ///
    /// # Errors
    ///
    /// As `App::create_folder` and `App::add_feed`.
    pub fn add_feed(&self, account_id: &str, url: &str, folder: FeedFolder) -> Result<String> {
        let (folder_id, made) = match folder {
            FeedFolder::None => (None, None),
            FeedFolder::Existing { id } => (Some(id), None),
            FeedFolder::New { title } => {
                let before = self.app.library(account_id)?.folders;
                let id = self.app.create_folder(account_id, &title)?;
                let existed = before.iter().any(|f| f.id == id);
                (Some(id.clone()), (!existed).then_some(id))
            }
        };
        let added = self
            .runtime
            .block_on(self.app.add_feed(account_id, url, folder_id.as_deref()));
        if added.is_err()
            && let Some(made) = made
        {
            // Tidying up: the error the user is told is adding the feed's. An empty
            // folder left behind is harmless.
            let _ = self.app.delete_folder(account_id, &made);
        }
        Ok(added?)
    }

    /// Removes a feed of the local account, with its articles, starred ones too.
    ///
    /// # Errors
    ///
    /// As `App::unsubscribe`.
    pub fn unsubscribe(&self, account_id: &str, feed_id: &str) -> Result<()> {
        Ok(self.app.unsubscribe(account_id, feed_id)?)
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

    /// Syncs every account that is due a sync on its schedule and blocks until they are
    /// done: the background work Android runs while the app isn't open.
    pub fn sync_due(&self) {
        self.runtime.block_on(self.app.sync_due());
    }

    /// Hands `listener` each change to a cache and each sync status from now on, on a
    /// background thread.
    pub fn watch(&self, listener: Arc<dyn ChangeListener>) {
        let (mut changes, mut statuses) = (self.app.changes(), self.app.subscribe());
        self.runtime.spawn(async move {
            loop {
                tokio::select! {
                    change = changes.recv() => match change {
                        Ok(change) => listener.on_change(Some(change.account_id)),
                        Err(RecvError::Lagged(_)) => listener.on_change(None),
                        Err(RecvError::Closed) => break,
                    },
                    status = statuses.recv() => match status {
                        Ok(status) => listener.on_status(status.account_id),
                        // A later status says the same of the account: the list reloads.
                        Err(RecvError::Lagged(_)) => listener.on_change(None),
                        Err(RecvError::Closed) => break,
                    },
                }
            }
        });
    }
}

impl Skvaller {
    /// `articles` as the list shows them, each with its feed's title.
    fn rows(&self, account_id: &str, articles: Vec<ArticleSummary>) -> Result<Vec<ArticleRow>> {
        let library = self.app.library(account_id)?;
        Ok(articles
            .into_iter()
            .map(|a| ArticleRow {
                feed_title: library.feed(&a.feed_id).map_or_default(|f| f.title.clone()),
                id: a.id,
                feed_id: a.feed_id,
                title: a.title,
                published: a.published,
                read: a.read,
                starred: a.starred,
                thumbnail: a.thumbnail,
            })
            .collect())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn open() -> (tempfile::TempDir, Arc<Skvaller>) {
        let dir = tempfile::tempdir().unwrap();
        let path = |name: &str| dir.path().join(name).to_string_lossy().into_owned();
        let app = Skvaller::open(path("data"), path("config"), 0).unwrap();
        (dir, app)
    }

    /// A server on this machine that answers every request with an image, so a `None`
    /// from it means refused, not unreachable.
    fn local_server() -> u16 {
        use std::io::{Read, Write};
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        std::thread::spawn(move || {
            for mut stream in listener.incoming().flatten() {
                let _ = stream.read(&mut [0; 1024]);
                let _ = stream.write_all(
                    b"HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: 4\r\n\r\nPNG!",
                );
            }
        });
        port
    }

    #[test]
    fn the_reader_loads_nothing_local_or_private() {
        let (_dir, app) = open();
        let port = local_server();
        for url in [
            format!("http://127.0.0.1:{port}/a.png"),
            format!("http://localhost:{port}/a.png"),
            "http://[::1]:9/a.png".to_owned(),
            "http://192.168.1.1/a.png".to_owned(),
            "file:///etc/passwd".to_owned(),
            "content://settings/system".to_owned(),
            "data:image/png;base64,AAAA".to_owned(),
            "not a url".to_owned(),
        ] {
            assert!(app.fetch(&url).is_none(), "{url} was loaded");
        }
    }
}
