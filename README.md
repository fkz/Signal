# Bird for Android

Bird lets you read voice messages in your chats and follow along as they play. It’s an unofficial ARM64 fork of [Signal Android](https://github.com/signalapp/Signal-Android), unaffiliated with Signal. **Use at your own risk.**

## Transcribe a voice message

1. Install [Scrib](https://github.com/23rd/Scrib), an Android app that transcribes speech offline. Open Scrib and choose your language to download a local model.
2. In Bird, press and hold a downloaded voice message, tap **Transcribe** and choose **Scrib**.
3. Read the transcript below the player or tap **Transcript details** for a full-screen view. If the app provides timestamps, tap a line to play from there.

<img src="docs/transcript-details.jpg" width="300" alt="Bird showing a German voice message transcribed by Scrib, with the current passage in bold and playback controls below.">

Bird saves transcripts locally and never sends them to the chat. Scrib processes audio on your phone with a local model. Other [Open Transcribe](https://github.com/23rd/Scrib/blob/master/CONTRACT.md) apps may store or upload recordings.

For hands-free transcription, turn on **Settings → Chats → Automatically transcribe incoming voice messages**. This sends downloaded voice messages from accepted chats to your chosen app, **including disappearing messages**. It’s off by default. View-once messages are always excluded.

## Get Bird

- **[F-Droid](https://fkz.github.io/Signal/)** — Scan the QR code to add Bird’s repository, then install Bird. Check the repository key’s SHA-256 fingerprint below.
- **[Signed preview APK](https://fkz.github.io/Signal/preview/)** — Sign in to GitHub and open the APK on your phone. Install over Bird without uninstalling it. Previews can change your database, and installing a release won’t undo those changes.

```text
BACC588E78F6BA9EE14C61C58FF6E125F2B0C4971AE7509E01F571B1D9F4A2E3
```

## License

Signal Android is licensed under the [AGPL-3.0](https://github.com/signalapp/Signal-Android/blob/v8.39.2/LICENSE). The patches are licensed under AGPL-3.0-only. When distributing builds, include the applicable license and make the complete corresponding source available.

The Bird icon adapts [Kingfisher icon.svg](https://commons.wikimedia.org/wiki/File:Kingfisher_icon.svg) (vector by Hogweard, silhouette by W.carter, photo by Andreas Trepte) under [CC BY-SA 2.5](https://creativecommons.org/licenses/by-sa/2.5/). The adapted icon is mirrored, recolored and paired with an envelope. The adapted icon artwork is also available under CC BY-SA 2.5.
