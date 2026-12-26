#!/usr/bin/env bash
# Turns the copy of your project in ~/HexCast into a clean public project.
# It only touches ~/HexCast. Your original ~/hexcast-android is not changed.
set -u
cd "$(dirname "$0")/.." || exit 1
ROOT=$(pwd)
echo "== Cleaning $ROOT"

# 1. Old files that are no longer used
rm -f app/src/main/java/com/hexrush/hexcast/{CameraFeed,CameraPreview,SelfView,RecordOverlay}.kt
rm -f .github/workflows/android.yml

# 2. Never ship signing material or local settings
find . -type f \( -name '*.jks' -o -name '*.keystore' -o -name '*.p12' \
  -o -name '*.pem' -o -name 'keystore.properties' -o -name 'local.properties' \
  -o -name 'google-services.json' -o -name '.env' \) -not -path './.git/*' \
  -print -delete

# 3. Manifest: no backups, no camera, Bluetooth mic
M=app/src/main/AndroidManifest.xml
if [ ! -f "$M" ]; then echo "!! $M not found"; exit 1; fi
if grep -q 'android:allowBackup=' "$M"; then
  sed -i 's/android:allowBackup="[a-z]*"/android:allowBackup="false"/' "$M"
else
  sed -i 's#<application#<application android:allowBackup="false"#' "$M"
fi
sed -i '/android.permission.CAMERA"/d;/FOREGROUND_SERVICE_CAMERA/d;/android.hardware.camera/d' "$M"
sed -i 's/|camera//g;s/camera|//g' "$M"
if ! grep -q "android.permission.BLUETOOTH_CONNECT" "$M"; then
  sed -i 's#<application#<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />\n    <application#' "$M"
fi
if grep -q 'android:debuggable' "$M"; then
  sed -i 's/ android:debuggable="[a-z]*"//' "$M"
fi

# 4. Build file: apply the release helper (idempotent)
B=app/build.gradle.kts
if [ ! -f "$B" ]; then echo "!! $B not found (is the project Groovy?)"; exit 1; fi
if ! grep -q 'hexcast-release.gradle.kts' "$B"; then
  printf '\napply(from = "hexcast-release.gradle.kts")\n' >> "$B"
fi

# 5. Contact email for the privacy pages
if grep -q YOUR_EMAIL PRIVACY.md docs/privacy.html 2>/dev/null; then
  printf "Contact email to show on the privacy page: "
  read -r EMAIL
  if [ -n "$EMAIL" ]; then
    sed -i "s/YOUR_EMAIL/$EMAIL/g" PRIVACY.md docs/privacy.html
  fi
fi

# 6. Secret scan: stop if anything looks like a credential
echo "== Scanning for secrets"
HITS=$(grep -rInE \
  'AIza[0-9A-Za-z_-]{35}|-----BEGIN [A-Z ]*PRIVATE KEY|gh[pousr]_[A-Za-z0-9]{30,}|GOCSPX-[A-Za-z0-9_-]+|client_secret[\"'"'"' ]*[:=][\"'"'"' ]*[A-Za-z0-9_-]{16,}|(sk|rk)_live_[A-Za-z0-9]{10,}|apps\.googleusercontent\.com' \
  --include='*.kt' --include='*.java' --include='*.kts' --include='*.gradle' \
  --include='*.xml' --include='*.properties' --include='*.yml' --include='*.json' \
  --include='*.md' . 2>/dev/null | grep -v '^./.git/' || true)
if [ -n "$HITS" ]; then
  echo "!! Possible secrets found. Fix these first, then run this script again:"
  echo "$HITS"
  exit 1
fi
echo "No secrets found."
echo "== Manifest permissions now:"
grep -n 'uses-permission\|allowBackup\|foregroundServiceType' "$M"
echo "== Done. Next: bash tools/publish.sh"
