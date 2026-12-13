#!/bin/sh
# See README for the Android SDK, NDK, JDK and Go toolchain requirements.
set -eu
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17}"
cd "$(dirname "$0")"
tools="$ANDROID_HOME/build-tools/${BEBES_BUILD_TOOLS:-35.0.0}"
android_jar="$ANDROID_HOME/platforms/android-${BEBES_COMPILE_SDK:-36}/android.jar"
output="${BEBES_APK_OUTPUT:-$PWD/build/Bebes-Client-0.4.0-preview.apk}"
case "${BEBES_CHANNEL:-preview}" in
  release) : "${BEBES_RELEASE_KEY:?release keystore required}" "${BEBES_PASSWORD_FILE:?private password file required}" "${BEBES_APK_OUTPUT:?explicit output file required}";;
  preview) ;;
  *) exit 2;;
esac
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
export PATH="$JAVA_HOME/bin:$PATH"
mkdir -p "$work/classes" "$work/dex" "$work/tests" "$(dirname "$output")"
aar="$work/hybrid.aar"
# Some x/net releases read the peer's idle timeout but omit its own from
# transport parameters. Advertise the Android timeout to the single-session
# pilot so it can release a lost connection even if the close packet is lost.
(cd hybrid && go mod download golang.org/x/net github.com/wlynxg/anet)
net_module=$(cd hybrid && go list -m -f '{{.Dir}}' golang.org/x/net)
cp -R hybrid "$work/hybrid"
cp -R "$net_module" "$work/xnet"
chmod -R u+w "$work/xnet"
conn="$work/xnet/quic/conn.go"
if ! grep -q 'maxIdleTimeout:' "$conn"; then
    sed '/peerHostname, transportParameters{/a\
        maxIdleTimeout: config.maxIdleTimeout(),
' "$conn" > "$work/conn.go"
    grep -q 'maxIdleTimeout: config.maxIdleTimeout(),' "$work/conn.go"
    mv "$work/conn.go" "$conn"
fi
# anet 0.0.5 tries to overwrite two private IPv6 caches in Go.
# Keep the caches local and leave the Go linker checks enabled.
anet_module=$(cd hybrid && go list -m -f '{{.Dir}}' github.com/wlynxg/anet)
cp -R "$anet_module" "$work/anet"
chmod -R u+w "$work/anet"
sed '/^\/\/go:linkname zoneCache/d' "$anet_module/interface_android.go" > "$work/anet/interface_android.go"
transport="$PWD/../transportlab"
(cd "$work/hybrid" && go mod edit -replace="bebes.local/labtransport=$transport" -replace="golang.org/x/net=$work/xnet" -replace="github.com/wlynxg/anet=$work/anet" &&
    gomobile bind -target=android -androidapi=29 -trimpath \
    -ldflags='-s -w -extldflags=-Wl,-z,max-page-size=16384,-z,common-page-size=16384' -o "$aar" .)
unzip -qp "$aar" classes.jar > "$work/hybrid.jar"
unzip -q "$aar" 'jni/*' -d "$work/native"
mv "$work/native/jni" "$work/native/lib"
javac --release 8 -encoding UTF-8 -classpath "$android_jar:$work/hybrid.jar" -d "$work/classes" src/net/bebes/protocol/client/*.java
javac --release 8 -encoding UTF-8 -classpath "$work/classes:$work/hybrid.jar" -d "$work/tests" test/net/bebes/protocol/client/*.java
java -cp "$work/hybrid.jar:$work/classes:$work/tests" net.bebes.protocol.client.WireTest
java -cp "$work/hybrid.jar:$work/classes:$work/tests:$android_jar" net.bebes.protocol.client.ClientStoreTest
java -cp "$work/hybrid.jar:$work/classes:$work/tests:$android_jar" net.bebes.protocol.client.RecoveryTest
java -cp "$work/hybrid.jar:$work/classes:$work/tests:$android_jar" net.bebes.protocol.client.GatewayCheckTest
java -cp "$work/hybrid.jar:$work/classes:$work/tests:$android_jar" net.bebes.protocol.client.NativeTextTest
java -cp "$work/hybrid.jar:$work/classes:$work/tests:$android_jar" net.bebes.protocol.client.RoutingTest
java -cp "$work/classes:$work/tests" net.bebes.protocol.client.SpeedProbeTest
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --release --min-api 29 --lib "$android_jar" --output "$work/dex" "$work/classes.jar" "$work/hybrid.jar"
"$tools/aapt2" compile --dir res -o "$work/compiled-res.zip"
cp AndroidManifest.xml "$work/AndroidManifest.xml"
if [ "${BEBES_CHANNEL:-preview}" = release ]; then
    sed 's/package="net.bebes.protocol.client.lab"/package="net.bebes.protocol.client"/' AndroidManifest.xml > "$work/AndroidManifest.xml"
fi
"$tools/aapt2" link -o "$work/resources.apk" -I "$android_jar" -A assets --manifest "$work/AndroidManifest.xml" "$work/compiled-res.zip"
(cd "$work/dex" && zip -q -0 "$work/resources.apk" classes.dex)
(cd "$work/native" && zip -q -0 -r "$work/resources.apk" lib)
"$tools/zipalign" -P 16 -f 4 "$work/resources.apk" "$work/aligned.apk"
if [ "${BEBES_CHANNEL:-preview}" = release ]; then
    "$tools/apksigner" sign --ks "$BEBES_RELEASE_KEY" --ks-key-alias bebes-release --ks-pass file:"$BEBES_PASSWORD_FILE" \
      --v4-signing-enabled false --out "$output" "$work/aligned.apk"
else
# Disposable build key by default. A caller may reuse a dedicated private development key.
key="${BEBES_DEBUG_KEY:-$work/local-debug.jks}"
if [ ! -f "$key" ]; then
    keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias androiddebugkey \
      -dname "CN=Bebes Local Development" -keyalg RSA -keysize 2048 -validity 3650 -noprompt
fi
"$tools/apksigner" sign --ks "$key" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android \
  --v4-signing-enabled false --out "$output" "$work/aligned.apk"
fi
"$tools/apksigner" verify --verbose "$output"
