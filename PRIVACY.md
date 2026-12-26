# HexCast privacy policy

*Last updated: 2026-12-27*

HexCast is an Android app that streams your phone screen to services you choose (YouTube, Twitch, Kick).
It has no server and no account of its own. **The developer never receives your data.**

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

## Contact

Questions: saarush899@gmail.com
