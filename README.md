# Bird for Android

Bird lets you read voice messages in your chats and follow along as they play. It’s an unofficial ARM64 fork of [Signal Android](https://github.com/signalapp/Signal-Android), unaffiliated with Signal. **Use at your own risk.**

## Transcribe a voice message

1. Install [Scrib](https://github.com/23rd/Scrib), an Android app that transcribes speech offline. Open Scrib and choose your language to download a local model.
2. In Bird, press and hold a downloaded voice message, tap **Transcribe** and choose **Scrib**. Tap a recent language code or **Auto** under the app name, or use **…** to see all supported languages. Your choice applies only to that message.
3. Read the transcript below the player or tap **Transcript details** for a full-screen view. If the app provides timestamps, tap a line to play from there.

<img src="docs/transcript-details.jpg" width="300" alt="Bird showing a German voice message transcribed by Scrib, with the current passage in bold and playback controls below.">

Bird saves transcripts locally and never sends them to the chat. Scrib processes audio on your phone with a local model. Other [Open Transcribe](https://github.com/23rd/Scrib/blob/master/CONTRACT.md) apps may store or upload recordings.

For hands-free transcription, turn on **Settings → Chats → Automatically transcribe incoming voice messages**. Choose an app and, if offered, a default language. This sends downloaded voice messages from accepted chats to your chosen app, **including disappearing messages**. It’s off by default. View-once messages are always excluded.

## Install with F-Droid

Scan the QR code on [Bird’s repository page](https://fkz.github.io/Signal/) to add it to F-Droid. Then search for **Bird** and tap **Install**.

<details>
<summary>Preview builds for testing</summary>

[Download the signed preview APK](https://fkz.github.io/Signal/preview/) (GitHub sign-in required). Install it over Bird without uninstalling. Previews can change your database, and installing a release won’t undo those changes.

</details>

## Changes from Signal

- **Voice message transcription** — Transcribe downloaded voice messages with [Open Transcribe](https://github.com/23rd/Scrib/blob/master/CONTRACT.md) apps, with synced playback, language shortcuts and optional automatic transcription.
- **Share attachments from chat** — Share a single downloaded voice message, photo, video or document directly from the message menu (excluding albums and view-once media).
- **Reaction timestamps, feed and history** — See when reactions were sent, and optionally enable **Recent reactions** and local **Reaction history** (changed and removed reactions) in **Settings → Labs**.
- **Contact linked devices** — View how many secondary sessions Bird knows for a contact in one-to-one profiles (adapted from [Molly](https://github.com/mollyim/mollyim-android/commit/4c4bc29f2b6492e7bca0ced259b7b9c4b824b45f)).
- **Labs and Internal Details** — Unlock Signal’s **Settings → Labs**, **Settings → Internal Settings** and message/conversation **Internal Details** in release builds.
- **Separate identity and Bird branding** — Installs alongside official Signal under `io.github.fkz.signal` with separate storage, F-Droid updates and Bird launcher, splash and notification icons.

All changes are maintained as patches in [`patches/`](patches).

## License

Signal Android and Bird’s code patches share the same [GNU AGPLv3](https://github.com/signalapp/Signal-Android/blob/v8.39.2/LICENSE) terms. When distributing builds, include the applicable license and make the complete corresponding source available.

The Bird icon adapts [Kingfisher icon.svg](https://commons.wikimedia.org/wiki/File:Kingfisher_icon.svg) (vector by Hogweard, silhouette by W.carter, photo by Andreas Trepte) under [CC BY-SA 2.5](https://creativecommons.org/licenses/by-sa/2.5/). The adapted icon is mirrored, recolored and paired with an envelope. The adapted icon artwork is also available under CC BY-SA 2.5.
