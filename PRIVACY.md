# HexCast privacy policy

*Last updated: 2026-12-27*

HexCast is an Android app that streams your phone screen to services you choose (YouTube, Twitch, Kick).
It has no account of its own. **The developer never receives your Google, Twitch or Kick data, your screen or your stream.** The optional Voice chat feature uses a small coordination server (see "Voice chat" below).

## What the app accesses

- **Your YouTube account** (only if you connect it) through Google sign-in, using the scope
  `https://www.googleapis.com/auth/youtube.force-ssl`. It is used to create, schedule, start, edit, list and
  delete *your own* live broadcasts, read your channel name and statistics, and read live chat and viewer
  counts of your own streams.
- **Your Twitch and Kick accounts** (only if you connect them), to read your stream key, channel stats,
  chat and viewer count and to set your stream title.
- **Screen and audio**, by Android's screen-capture permission and the microphone permission, only while a
  stream is running. They are sent only to the stream address you chose.
- **Overlay, notification and Bluetooth permissions** only to show the control bubble, the "stream is running"
  notice and to use a Bluetooth microphone.

## Voice chat (optional)

Only if you join a voice room in the Voice tab:

- Your microphone sound goes **directly to the other people in the room** (peer to peer) and is encrypted by WebRTC.
  If a direct connection is not possible it passes through a relay server (Metered) that only forwards encrypted data.
- A small server run by the developer (on Cloudflare) receives the room code, your display name and your IP address,
  only to connect people to each other. It does not record or store sound, and keeps no accounts, logs or room history.
- Your display name is saved on your phone. Nothing from voice chat is used for ads or analytics.

## Where data is kept

Sign-in tokens, stream keys and secrets are stored **on your phone only**, encrypted with a key held in the
Android Keystore. Settings, pictures and music you add stay in the app's private storage.
Nothing is sent to the developer or to any analytics or advertising service.

## What leaves your phone

- Requests to Google/YouTube, Twitch and Kick APIs, and your stream to the servers you pick.
- A request to `api.github.com` when the app opens, to check for a newer version. It contains no personal data.

## Sharing

HexCast does not sell, share or transfer your data to anyone.
HexCast's use of information received from Google APIs adheres to the
[Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy),
including the Limited Use requirements.

HexCast uses YouTube API Services. By using it you also agree to the
[YouTube Terms of Service](https://www.youtube.com/t/terms) and the
[Google Privacy Policy](http://www.google.com/policies/privacy).

## Your control

- Tap **Disconnect** in Settings to delete the saved sign-in for a service. Uninstalling the app deletes
  everything it stored.
- You can revoke HexCast's access to your Google account at any time at
  <https://security.google.com/settings/security/permissions>.

## Text chat and profile (voice rooms)

- Messages you send in a room chat go through the room server to the people in that room right now. They are **not stored**:
  nothing is kept on the server, and the chat disappears on your phone when you leave.
- Your username, avatar color, recent room codes and simple counters are saved **on your phone only**.
- Your username and avatar color are shown to the other people in the room.

## Do Not Disturb (optional)

- If you turn on "Hide notifications from the stream", HexCast switches Do Not Disturb to alarms only while you stream and restores your old setting afterwards.
  It does **not** read your notifications. It only changes that one setting, with your permission.

## Accessibility service (optional, experimental)

- If you turn it on, HexCast runs an accessibility service **only** to draw its live bubble on top of games.
  It does **not** read your screen, your taps, or anything you type, and it sends nothing anywhere.
  You can turn it off any time in Android Accessibility settings.

## Contact

Questions: saarush899@gmail.com
