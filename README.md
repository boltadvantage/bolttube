# BoltTube

A YouTube client for Android that works like a podcast app. New videos from the channels you
subscribe to land in an **inbox**; you move the ones you want into a **queue**, reorder it, and it
plays through in order — in the foreground as video or in the background as audio.

No Google account, no Google libraries, no ads, no tracking. Subscriptions, queue and playback
positions are stored only on the device. The app talks to YouTube directly and anonymously
(YouTube still sees your IP address).

## Features

- **Inbox** — new videos from subscriptions. Swipe right to queue, left to dismiss; tap to play now.
- **Queue** — drag to reorder, swipe to remove. Finished videos leave the queue and the next one starts.
- **Subscriptions** — search for channels or paste a link. Import from Grayjay, NewPipe or Google
  Takeout exports. Per channel: send new videos to the inbox, straight to the queue, or ignore them.
- **Player** — background playback with lock screen controls, remembers where you stopped,
  speed up to 3×, quality cap, audio-only mode (video isn't downloaded in the background).
- Regular videos only: Shorts and live streams are left out of the feed.
- Share a YouTube link to BoltTube to add it to the queue.

## Install

Add `https://github.com/boltadvantage/bolttube` to [Obtainium](https://github.com/ImranR98/Obtainium),
or download the APK from [Releases](https://github.com/boltadvantage/bolttube/releases).

## Build

    ./build.sh            # debug APK in out/
    ./build.sh release    # signed release APK (needs the release keystore)

Needs JDK 17 and the Android SDK.

## Credits and license

YouTube access is provided by [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor);
playback by AndroidX Media3. Licensed under the GPL-3.0 (see `LICENSE`).

BoltTube is not affiliated with YouTube or Google.
