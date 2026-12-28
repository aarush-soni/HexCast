#!/usr/bin/env bash
# Adds the Voice feature to your HexCast project (run once, after unzipping).
# It sets the voice server address, the permissions, the libraries and
# updates the privacy policy.
set -u
cd "$(dirname "$0")/.." || exit 1

SRC="$HOME/HexVoice/app/src/main/java/com/hexrush/hexvoice/ServerConfig.kt"
[ -f "$SRC" ] || { echo "Cannot find ~/HexVoice. Set up HexVoice first."; exit 1; }
BASE=$(grep -o 'BASE = "[^"]*"' "$SRC" | cut -d'"' -f2)
if [ -z "$BASE" ] || [ "$BASE" = "SERVER_NOT_SET" ]; then
  echo "HexVoice has no server address yet. Run HexVoice's secrets.sh first."
  exit 1
fi
CFG=app/src/main/java/com/hexrush/hexcast/voice/ServerConfig.kt
sed -i "s#BASE = \"[^\"]*\"#BASE = \"$BASE\"#" "$CFG"
echo "Voice server: $BASE"

# ---- manifest ----
M=app/src/main/AndroidManifest.xml
for P in INTERNET RECORD_AUDIO MODIFY_AUDIO_SETTINGS FOREGROUND_SERVICE \
         FOREGROUND_SERVICE_MICROPHONE POST_NOTIFICATIONS; do
  if ! grep -q "android.permission.$P\"" "$M"; then
    sed -i "0,/<application/s##<uses-permission android:name=\"android.permission.$P\" />\n    <application#" "$M"
  fi
done
if ! grep -q 'voice.VoiceService' "$M"; then
  sed -i 's#</application>#    <service android:name=".voice.VoiceService" android:exported="false" android:foregroundServiceType="microphone" />\n    </application>#' "$M"
fi

# ---- libraries ----
G=app/build.gradle.kts
if ! grep -q 'stream-webrtc-android' "$G"; then
  cat >> "$G" <<'EOG'

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.getstream:stream-webrtc-android:1.3.9")
}

android {
    defaultConfig {
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
}
EOG
fi
PG=app/proguard-rules.pro
grep -q 'org.webrtc' "$PG" 2>/dev/null || echo '-keep class org.webrtc.** { *; }' >> "$PG"

# ---- privacy policy ----
if ! grep -q 'Voice chat (optional)' PRIVACY.md; then
  sed -i 's#^It has no server and no account of its own\. \*\*The developer never receives your data\.\*\*#It has no account of its own. **The developer never receives your Google, Twitch or Kick data, your screen or your stream.** The optional Voice chat feature uses a small coordination server (see "Voice chat" below).#' PRIVACY.md
  awk '
    /^## Where data is kept/ && !done {
      print "## Voice chat (optional)"
      print ""
      print "Only if you join a voice room in the Voice tab:"
      print ""
      print "- Your microphone sound goes **directly to the other people in the room** (peer to peer) and is encrypted by WebRTC."
      print "  If a direct connection is not possible it passes through a relay server (Metered) that only forwards encrypted data."
      print "- A small server run by the developer (on Cloudflare) receives the room code, your display name and your IP address,"
      print "  only to connect people to each other. It does not record or store sound, and keeps no accounts, logs or room history."
      print "- Your display name is saved on your phone. Nothing from voice chat is used for ads or analytics."
      print ""
      done=1
    }
    { print }
  ' PRIVACY.md > PRIVACY.md.new && mv PRIVACY.md.new PRIVACY.md
fi
H=docs/privacy.html
if [ -f "$H" ] && ! grep -q 'Voice chat (optional)' "$H"; then
  sed -i 's#<p>It has no server and no account of its own\. <b>The developer never receives your data\.</b></p>#<p>It has no account of its own. <b>The developer never receives your Google, Twitch or Kick data, your screen or your stream.</b> The optional Voice chat feature uses a small coordination server (see &quot;Voice chat&quot; below).</p>#' "$H"
  awk '
    /<h2>Where data is kept<\/h2>/ && !done {
      print "<h2>Voice chat (optional)</h2>"
      print "<p>Only if you join a voice room in the Voice tab:</p>"
      print "<ul>"
      print "<li>Your microphone sound goes <b>directly to the other people in the room</b> (peer to peer) and is encrypted by WebRTC. If a direct connection is not possible it passes through a relay server (Metered) that only forwards encrypted data.</li>"
      print "<li>A small server run by the developer (on Cloudflare) receives the room code, your display name and your IP address, only to connect people to each other. It does not record or store sound, and keeps no accounts, logs or room history.</li>"
      print "<li>Your display name is saved on your phone. Nothing from voice chat is used for ads or analytics.</li>"
      print "</ul>"
      done=1
    }
    { print }
  ' "$H" > "$H.new" && mv "$H.new" "$H"
fi
sed -i 's#^- No account, no server, no analytics\.#- No account and no analytics. Optional voice chat uses a tiny coordination server.#' README.md 2>/dev/null

echo "Voice added. Now run: bash tools/release.sh 0.5.0 \"Voice chat with friends\""
