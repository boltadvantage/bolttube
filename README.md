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
- **Saved** — keep videos in your own categories; a category can play through like a playlist.
- **Downloads** — download any video for offline viewing, or have videos from subscribed channels
  download as they enter the queue (off, Wi-Fi only, or any network). Clean-up rules free the
  space again: after playing (right away, after 7 days, or never), when a video is removed or
  dismissed, with or without sparing videos in a saved category.
- **Up next countdown** — when a video ends, a 10 second countdown in the corner lets you cancel
  the next one. Autoplay can be turned off entirely.
- **Full screen gestures** — in landscape, slide a thumb up or down the left edge for brightness
  and the right edge for volume. A thin red line along the bottom shows how far along you are.
- **Settings** (gear icon) — default speed, quality, autoplay, downloads, categories, sign in/out.

## When YouTube asks for a sign-in

On some connections (VPNs especially) YouTube refuses anonymous playback with "Sign in to confirm
you're not a bot". BoltTube then works through these steps, stopping at the first that plays:

1. The normal anonymous lookup, at your chosen quality.
2. An anonymous lookup made the way YouTube's website makes it. This usually plays at 360p.
3. Only if you have signed in (Settings → YouTube account): the same lookup with your
   account attached.

The sign-in is optional and happens on Google's own page. BoltTube never sees the password; it
keeps the resulting session in its private storage, leaves it out of backups, and sends it with
nothing except step 3. Feeds, search, thumbnails and all other playback stay anonymous.

## Install

Add `https://github.com/boltadvantage/bolttube` to [Obtainium](https://github.com/ImranR98/Obtainium),
or download the APK from [Releases](https://github.com/boltadvantage/bolttube/releases).

## Build

    ./build.sh            # debug APK in out/
    ./build.sh release    # signed release APK (needs the release keystore)

Needs JDK 17 and the Android SDK.

## Credits and license

YouTube access is provided by [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor);
playback by AndroidX Media3. The website-style lookup uses the solver from
[yt-dlp/ejs](https://github.com/yt-dlp/ejs) (`app/src/main/assets/ejs`, Unlicense, release 0.9.0). Licensed under the GPL-3.0 (see `LICENSE`).

BoltTube is not affiliated with YouTube or Google.
