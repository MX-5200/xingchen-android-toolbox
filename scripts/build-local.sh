#!/usr/bin/env bash
set -euo pipefail
PROJECT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_ROOT="${XINGCHEN_BUILD_ROOT:-/root/workspace/.android-build}"
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}"
export ANDROID_HOME="${ANDROID_HOME:-$BUILD_ROOT/sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export ANDROID_USER_HOME="$BUILD_ROOT/android-user"
export GRADLE_USER_HOME="$BUILD_ROOT/gradle-home"
export TMPDIR="$BUILD_ROOT/tmp"
args=(--project-dir "$PROJECT_DIR" --no-daemon --console=plain)
if [[ $(uname -m) == aarch64 && -x "$BUILD_ROOT/aapt2" ]]; then
    args+=("-Pandroid.aapt2FromMavenOverride=$BUILD_ROOT/aapt2")
fi
exec "$BUILD_ROOT/gradle-9.9.3/bin/gradle" "${args[@]}" "$@"
