#!/usr/bin/env bash
# Android SDK を落とせない環境（dl.google.com に出られない）で、署名付き APK を作る手順。
# 使う物：Ubuntu の aapt2 / dalvik-exchange(dx) / zipalign / apksigner、gradle（Kotlin の翻訳だけ）、
#         コンパイル用の android.jar（github.com/Sable/android-platforms。APK には入らない）。
# 使い方：tools/build-apk-local.sh <キーストアのフォルダ（dataguradroid.keystore と keystore.properties）> <出力先フォルダ>
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
KSDIR="${1:?キーストアのフォルダ}"; OUT="${2:?出力先フォルダ}"
VER=$(grep -oP 'val appVersionName = "\K[^"]+' "$ROOT/app/build.gradle.kts")
CODE=$(grep -oP 'val appVersionCode = \K[0-9]+' "$ROOT/app/build.gradle.kts")
W=$(mktemp -d)
command -v aapt2 >/dev/null && command -v dalvik-exchange >/dev/null && command -v zipalign >/dev/null && command -v apksigner >/dev/null \
  || apt-get install -y -q aapt dalvik-exchange zipalign apksigner >/dev/null
SDK=/tmp/datagura-sdk; mkdir -p "$SDK"
for v in 30 34; do [ -s "$SDK/android-$v.jar" ] || curl -sfL -o "$SDK/android-$v.jar" "https://raw.githubusercontent.com/Sable/android-platforms/master/android-$v/android.jar"; done

# 1. Kotlin → class（dx は invokedynamic を扱えないので、ラムダはクラスにする）
mkdir -p "$W/kt/src/jp/urushihara/datagura"
cat > "$W/kt/src/jp/urushihara/datagura/BuildConfig.kt" <<K
package jp.urushihara.datagura
object BuildConfig { const val VERSION_NAME = "$VER"; const val VERSION_CODE = $CODE }
K
cat > "$W/kt/settings.gradle.kts" <<'K'
pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "apkbuild"
K
cat > "$W/kt/build.gradle.kts" <<K
plugins { kotlin("jvm") version "2.1.0" }
java { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }
kotlin { compilerOptions {
    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
    freeCompilerArgs.addAll("-Xlambdas=class", "-Xsam-conversions=class", "-Xstring-concat=inline")
} }
sourceSets["main"].kotlin.srcDirs("$ROOT/app/src/main/java", "$ROOT/core/src/main/kotlin", "src")
dependencies { compileOnly(files("$SDK/android-34.jar")) }
tasks.register<Copy>("copyLibs") { from(configurations.runtimeClasspath); into(layout.buildDirectory.dir("rt")) }
K
(cd "$W/kt" && gradle -q --console=plain compileKotlin copyLibs)
if find "$W/kt/build/classes" -name '*.class' -exec javap -c -p {} \; 2>/dev/null | grep -q invokedynamic; then echo "invokedynamic が残っています" >&2; exit 1; fi

# 2. class → dex
mkdir -p "$W/std" && (cd "$W/std" && unzip -q "$W"/kt/build/rt/kotlin-stdlib-*.jar && rm -rf META-INF/versions && find . -name module-info.class -delete)
dalvik-exchange --dex --min-sdk-version=26 --output="$W/classes.dex" "$W/kt/build/classes/kotlin/main" "$W/std"

# 3. 資源と AndroidManifest（namespace を package に入れる）
sed 's#<manifest xmlns:android="http://schemas.android.com/apk/res/android">#<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="jp.urushihara.datagura">#' \
  "$ROOT/app/src/main/AndroidManifest.xml" > "$W/AndroidManifest.xml"
aapt2 compile --dir "$ROOT/app/src/main/res" -o "$W/res.zip"
aapt2 link -I "$SDK/android-30.jar" --manifest "$W/AndroidManifest.xml" --min-sdk-version 26 --target-sdk-version 35 \
  --version-code "$CODE" --version-name "$VER" -o "$W/unsigned.apk" "$W/res.zip"
(cd "$W" && zip -q -j unsigned.apk classes.dex)

# 4. 整列と署名（固定キー）。指紋を確かめる
zipalign -p -f 4 "$W/unsigned.apk" "$W/aligned.apk"
export DG_KS_PASS=$(grep '^storePassword=' "$KSDIR/keystore.properties" | cut -d= -f2-)
mkdir -p "$OUT"
APK="$OUT/DataGuraDroid-v$VER.apk"
apksigner sign --ks "$KSDIR/dataguradroid.keystore" --ks-type PKCS12 --ks-key-alias dataguradroid \
  --ks-pass env:DG_KS_PASS --key-pass env:DG_KS_PASS --min-sdk-version 26 --out "$APK" "$W/aligned.apk"
FP=$(apksigner verify --print-certs "$APK" 2>/dev/null | grep -oP 'certificate SHA-256 digest: \K[0-9a-f]+' | head -1)
[ "$FP" = "e4dd23aab983a33c461ccd07f3b432c76108b64e46331abd36186dbf2dc6baf8" ] || { echo "署名キーの指紋が違います: $FP" >&2; exit 1; }
rm -f "$APK.idsig"
rm -rf "$W"
echo "$APK"
