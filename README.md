# HexCast

Live stream your Android screen to **YouTube, Twitch and Kick** from your phone. No computer needed.

*A Hexeck Production.*

## Download

Get the latest APK from the [Releases page](../../releases/latest), open it on your phone and install it
(Android will ask you to allow installs from your browser once).

HexCast checks this page when it opens and tells you when a new version is ready.

## What it does

- Stream to one platform or several at once. YouTube is optional.
- Chat, viewer count and controls in a small floating bubble.
- Game sound plus microphone mixer, with a choice of phone, wired or Bluetooth mic.
- "Starting soon", "be right back" and "ending" screensavers, with music.
- Chat, timer, viewer count and logo shown on the video itself.
- Schedule YouTube streams and manage your past streams.

Open **Settings > How to use HexCast** in the app for a step-by-step guide.

## Privacy and security

- No account and no analytics. Optional voice chat uses a tiny coordination server. See [PRIVACY.md](PRIVACY.md).
- Sign-ins and stream keys are stored encrypted on your phone (Android Keystore).
- The source code contains no secrets. YouTube sign-in uses Google's own sign-in, Twitch uses a public
  client id, and Kick credentials are never built in.
- Every release is signed by the same key. Android refuses to install a fake "update" signed by anyone else.

## Build it yourself

Fork the repo, add the secrets `KEYSTORE_B64` and `KEYSTORE_PASSWORD` (see `tools/make-keystore.sh`) and push to `main`.
GitHub Actions builds and publishes a release whenever the number in `VERSION` changes.

## License

MIT, see [LICENSE](LICENSE).
