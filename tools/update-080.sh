#!/usr/bin/env bash
# Adds the experimental accessibility service to the manifest and the privacy policy. Safe to run twice.
cd "$(dirname "$0")/.." || exit 1
M=app/src/main/AndroidManifest.xml
if ! grep -q 'HexA11yService' "$M"; then
  sed -i '0,/<\/application>/s##    <service\n            android:name=".HexA11yService"\n            android:exported="false"\n            android:label="HexCast bubble"\n            android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">\n            <intent-filter>\n                <action android:name="android.accessibilityservice.AccessibilityService" />\n            </intent-filter>\n            <meta-data\n                android:name="android.accessibilityservice"\n                android:resource="@xml/hex_a11y" />\n        </service>\n    </application>#' "$M"
fi
grep -q 'HexA11yService' "$M" && echo "Manifest OK" || echo "!! Manifest not patched, send me your AndroidManifest.xml"
if ! grep -q 'Accessibility service (optional' PRIVACY.md; then
  awk '
    /^## Contact/ && !d {
      print "## Accessibility service (optional, experimental)"
      print ""
      print "- If you turn it on, HexCast runs an accessibility service **only** to draw its live bubble on top of games."
      print "  It does **not** read your screen, your taps, or anything you type, and it sends nothing anywhere."
      print "  You can turn it off any time in Android Accessibility settings."
      print ""
      d=1
    }
    { print }
  ' PRIVACY.md > PRIVACY.md.new && mv PRIVACY.md.new PRIVACY.md
fi
echo "Done. Now run: bash tools/release.sh 0.8.0 \"Experimental: keep the mic in game voice chat\""
