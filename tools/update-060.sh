#!/usr/bin/env bash
# Finishes the 0.6.0 update: permissions and privacy policy. Safe to run twice.
cd "$(dirname "$0")/.." || exit 1
M=app/src/main/AndroidManifest.xml
for P in ACCESS_NETWORK_STATE ACCESS_NOTIFICATION_POLICY; do
  if ! grep -q "android.permission.$P\"" "$M"; then
    sed -i "0,/<application/s##<uses-permission android:name=\"android.permission.$P\" />\n    <application#" "$M"
  fi
done
if ! grep -q 'Text chat and profile' PRIVACY.md; then
  awk '
    /^## Contact/ && !d {
      print "## Text chat and profile (voice rooms)"
      print ""
      print "- Messages you send in a room chat go through the room server to the people in that room right now. They are **not stored**:"
      print "  nothing is kept on the server, and the chat disappears on your phone when you leave."
      print "- Your username, avatar color, recent room codes and simple counters are saved **on your phone only**."
      print "- Your username and avatar color are shown to the other people in the room."
      print ""
      print "## Do Not Disturb (optional)"
      print ""
      print "- If you turn on \"Hide notifications from the stream\", HexCast switches Do Not Disturb to alarms only while you stream and restores your old setting afterwards."
      print "  It does **not** read your notifications. It only changes that one setting, with your permission."
      print ""
      d=1
    }
    { print }
  ' PRIVACY.md > PRIVACY.md.new && mv PRIVACY.md.new PRIVACY.md
fi
echo "Done. Now run: bash tools/release.sh 0.6.0 \"Voice chat upgrades, hide notifications while live, pre-live check\""
