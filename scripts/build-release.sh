#!/usr/bin/env bash
# 构建并签名 Release APK，输出到 release/LifeSkill-<版本>-release.apk。
# 沿用既有发布证书（默认本机调试证书），保证覆盖升级不被签名不一致拦住。
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."

VERSION=$(grep -m1 'versionName = ' app/build.gradle.kts | sed -E 's/.*"(.*)".*/\1/')
CODE=$(grep -m1 'versionCode = ' app/build.gradle.kts | sed -E 's/[^0-9]*([0-9]+).*/\1/')

export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
KS="${RELEASE_KEYSTORE:-$HOME/.android/debug.keystore}"
KS_PASS="${RELEASE_KEYSTORE_PASS:-android}"
unset RELEASE_KEYSTORE_PASS
ALIAS="${RELEASE_KEY_ALIAS:-androiddebugkey}"
BUILD_TOOLS=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)

OUT=release/LifeSkill-"$VERSION"-release.apk
[[ -f "$KS" && ! -e "$OUT" ]] || { echo '缺少原证书或已有同名 APK' >&2; exit 1; }
mkdir -p release
work="$(mktemp -d release/.sign.XXXXXX)"
trap 'rm -rf -- "$work"' EXIT

echo "版本 $VERSION ($CODE)，构建工具 $BUILD_TOOLS"
./gradlew :app:assembleRelease --console=plain -q

UNSIGNED=app/build/outputs/apk/release/app-release-unsigned.apk
"$BUILD_TOOLS"/zipalign -f -p 4 "$UNSIGNED" "$work/aligned.apk"
export KS_PASS
"$BUILD_TOOLS"/apksigner sign \
  --ks "$KS" --ks-key-alias "$ALIAS" \
  --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --v4-signing-enabled false --out "$work/signed.apk" "$work/aligned.apk"
unset KS_PASS
"$BUILD_TOOLS"/zipalign -c 4 "$work/signed.apk"
python3 scripts/workflow.py archive "$work/signed.apk"
