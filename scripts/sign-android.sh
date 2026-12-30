#!/bin/sh
# Builds the Android app and signs it for Google Play.
# The first run creates the upload key and asks you to choose its password. Keep a copy
# of the key file and the password: every update has to be signed with the same key.
set -e
key="${YOMOCHI_KEY:-$HOME/yomochi-upload.jks}"
cd "$(dirname "$0")/../android"
./gradlew -q bundleRelease
if [ ! -f "$key" ]; then
  echo "Creating the upload key at $key"
  keytool -genkeypair -keystore "$key" -alias upload -keyalg RSA -keysize 4096 -validity 10000 \
    -dname "CN=Yomochi, O=SeaStack Pvt Ltd"
  chmod 600 "$key"
fi
out=app/build/outputs/bundle/release
jarsigner -keystore "$key" -sigalg SHA256withRSA -digestalg SHA-256 \
  -signedjar "$out/yomochi.aab" "$out/app-release.aab" upload
echo "Signed: $PWD/$out/yomochi.aab"
