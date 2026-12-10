#!/bin/sh
# Builds the Android app's Rust library (crates/skvaller-ffi) for arm64 phones and
# emulators, generates its Kotlin bindings, copies the reader's CSS and the desktop
# app's text, and builds the debug APK. --release builds an optimized one instead, signed
# with the key SKVALLER_KEYSTORE names (see android/app/build.gradle.kts) or else the
# debug key; --install also installs it on the connected device or emulator.
#
# Needs the Android SDK (ANDROID_HOME, or ~/Library/Android/sdk), an NDK in it
# (ANDROID_NDK_HOME, or the newest there), cargo-ndk and the aarch64-linux-android target.
#
# Usage: scripts/android-build.sh [--release] [--install]
set -eu

variant=Debug
action=assemble
for arg in "$@"; do
  case "$arg" in
    --release) variant=Release ;;
    --install) action=install ;;
    *) echo "usage: $0 [--release] [--install]" >&2; exit 2 ;;
  esac
done
cargo_profile=""
[ "$variant" = Release ] && cargo_profile=--release

cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$(ls "$ANDROID_HOME/ndk" | sort -V | tail -1)"
  export ANDROID_NDK_HOME
fi

app=android/app/src/main
cargo ndk -t arm64-v8a -P 26 -o "$app/jniLibs" build -p skvaller-ffi --lib $cargo_profile
# cargo-ndk copies every cdylib it built; only skvaller-ffi's is loaded, the others are
# linked into it.
find "$app/jniLibs" -name '*.so' ! -name libskvaller_ffi.so -delete
# The bindings come from the library just built, so they always match it: cargo's own
# copy, as cargo-ndk strips the symbols they're read from out of a release's.
profile_dir=debug
[ "$variant" = Release ] && profile_dir=release
cargo run -q -p skvaller-ffi --bin uniffi-bindgen -- generate \
  --library "target/aarch64-linux-android/$profile_dir/libskvaller_ffi.so" \
  --language kotlin --out-dir "$app/kotlin" --no-format
# The reader's document looks as the desktop's does, the text is the desktop's, and so
# are the bundled fonts, with their licenses.
rm -rf "$app/assets"
mkdir -p "$app/assets"
cp crates/skvaller/src/frame.css "$app/assets/frame.css"
cp -R locales "$app/assets/locales"
cp -R crates/skvaller/fonts "$app/assets/fonts"

cd android
./gradlew -q "$action$variant"
