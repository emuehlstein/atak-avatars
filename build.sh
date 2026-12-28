#!/bin/sh
# Build the plugin against a specific ATAK SDK.
#
# The ATAK plugin registry matches the declared API version against the running ATAK
# exactly - "api version mismatch ... plugin will not load, version incorrect" - so the
# SDK you compile against and the ATAK on the device have to agree. This script keeps
# local.properties and -PatakVersion in sync so they cannot drift apart.
#
#   ./build.sh            # default: 5.9.0
#   ./build.sh 5.8.0      # for the takwerx emulator (ships ATAK 5.8.0.11)
#   ./build.sh 5.8.0 assembleCivRelease
set -e

VER="${1:-5.9.0}"
shift 2>/dev/null || true
TASK="${*:-assembleCivDebug}"

case "$VER" in
  5.9.0) SDK=/Volumes/mapdrive/atak/SDKs/ATAK-CIV-5.9.0.4-SDK ;;
  5.8.0) SDK="$HOME/src/atak-civ-sdk/ATAK-CIV-5.8.0.10-SDK" ;;
  5.7.0) SDK=/Volumes/mapdrive/atak/SDKs/ATAK-CIV-5.7.0.18-SDK ;;
  *) echo "unknown ATAK version: $VER (expected 5.7.0, 5.8.0 or 5.9.0)" >&2; exit 2 ;;
esac

if [ ! -d "$SDK" ]; then
  echo "SDK not found: $SDK" >&2
  [ "$VER" = "5.9.0" ] && echo "(the 5.9 SDK lives on mapdrive - is it mounted?)" >&2
  exit 2
fi

ANDROID_SDK="${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}"
JDK="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"

# Deliberately no takrepo.url: setting it flips takdev into DevKit mode, which then
# demands tak.gov artifactory credentials and fails.
cat > local.properties <<EOF
sdk.dir=$ANDROID_SDK
sdk.path=$SDK
takdev.plugin=$SDK/atak-gradle-takdev.jar
EOF

echo "ATAK $VER   SDK $SDK"
JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH" ./gradlew -PatakVersion="$VER" $TASK
