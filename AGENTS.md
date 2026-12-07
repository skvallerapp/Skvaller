# Skvaller

A desktop RSS reader (Windows, macOS, Linux).
It is a client for a sync service through the Google Reader API, with FreshRSS as the
first target. It also has a local account that fetches feeds itself, and several accounts
can be connected at once.

## Stack

Skvaller is being rebuilt as an all-Rust app. The Tauri + Svelte version is kept, frozen,
on the `tauri` branch: use it as the reference for features, text and styling, and don't
commit to it unless asked.

- `skvaller-core`: a Rust crate for sync, storage (SQLite via `rusqlite`) and the
  Google Reader API client. It contains no UI code.
- `skvaller-app`: config.json, the accounts' caches and the background sync, without a
  UI.
- `skvaller`: the window, in Dioxus Native (Blitz). The article renders in an
  `<iframe srcdoc>`, its own document. `--import-opml <file>` adds test feeds to a
  local account; `--seed-test <count>` adds synthetic articles.
- `skvaller-ffi` and `android/`: the Android app, in Kotlin and Jetpack Compose, calling
  `skvaller-app` through UniFFI. `scripts/android-build.sh` builds it.
- `locales/`: the app's text, one JSON file per language, carried over from the Tauri
  version. `en.json` is the source.

## Architecture rules

[ARCHITECTURE.md](ARCHITECTURE.md) says how the code keeps these rules: the data flow,
a map of the crates and modules, and the runtime. Read it before a change that crosses
crates or touches sync, the cache or untrusted HTML, and update it when one changes
how the pieces fit.

- **The UI never waits for the network.** The UI reads only from the local
  SQLite cache. Sync runs in the background and updates the cache.
- **Keep `skvaller-core` free of UI code.** It exposes data and commands and is tested
  on its own.
- **Article HTML is untrusted.** It never runs scripts, and its styles must not affect
  the rest of the app.
- **Never store the user's password.** Store only the access token, in the OS
  keychain, under `KEYCHAIN_SERVICE`. Keep that name unchanged.
- **Queued offline changes win.** The server never overwrites a queued local
  read or star change.
- **Reference platforms.** macOS sets the bar for polish. Linux sets the bar for
  performance; the Steam Deck is the low-power test machine. The article list must
  scroll smoothly with 5,000+ items.
- **Screen reader support** is a goal, but not a blocker for shipping a feature.
