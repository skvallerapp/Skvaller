#!/bin/sh
# Builds the Android app's Rust library (crates/skvaller-ffi) for arm64 phones and
# emulators, generates its Kotlin bindings, copies the reader's CSS and the text from the desktop app,
# and builds the debug APK. With --install it
# also installs it on the connected device or emulator.
#
# Needs the Android SDK (ANDROID_HOME, or ~/Library/Android/sdk), an NDK in it
# (ANDROID_NDK_HOME, or the newest there), cargo-ndk and the aarch64-linux-android target.
#
# Usage: scripts/android-build.sh [--install]
set -eu

task=assembleDebug
case "${1:-}" in
  --install) task=installDebug ;;
  "") ;;
  *) echo "usage: $0 [--install]" >&2; exit 2 ;;
esac

cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$(ls "$ANDROID_HOME/ndk" | sort -V | tail -1)"
  export ANDROID_NDK_HOME
fi

app=android/app/src/main
cargo ndk -t arm64-v8a -P 26 -o "$app/jniLibs" build -p skvaller-ffi --lib
# The bindings come from the library just built, so they always match it.
cargo run -q -p skvaller-ffi --bin uniffi-bindgen -- generate \
  --library "$app/jniLibs/arm64-v8a/libskvaller_ffi.so" \
  --language kotlin --out-dir "$app/kotlin" --no-format
# The reader's document looks as the desktop's does, and the text is the desktop's.
rm -rf "$app/assets"
mkdir -p "$app/assets"
cp crates/skvaller/src/frame.css "$app/assets/frame.css"
cp -R locales "$app/assets/locales"

cd android
./gradlew -q "$task"
