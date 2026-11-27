# Shieldfin

A Jellyfin client for Android TV, built for the NVIDIA Shield. Its main goal is
that your server only converts what the Shield really can't play.

**Status:** Active. Working client, daily-driven on an NVIDIA Shield (2019); versioned 0.1.x, still gaining features (see [Not done yet](#not-done-yet)).

**Stack:** Kotlin, Jetpack Compose for TV, Media3/ExoPlayer with Jellyfin's FFmpeg decoder, libass for styled subtitles, Jellyfin SDK (Jellyfin 10.10+ / 12 API). Dev tooling in Python and Shell.

## What it does differently

- **Direct play by default.** The device profile it sends to the server is built
  from the Shield's real hardware decoders, HDR support and HDMI audio sink.
  It isn't a fixed list.
  - **DTS and TrueHD** are decoded on the Shield by Jellyfin's FFmpeg build when
    the TV can't take them as bitstream. The server never transcodes the audio,
    which matters on a memory-tight server.
  - **Dolby Digital from TV recordings** (5.1 that drops to stereo at ad breaks)
    gets a fresh FFmpeg decoder at each switch. FFmpeg's decoder sets up for the
    first frame's channel layout and used to crash the app on the first frame
    with another one.
  - **Dolby Vision**: profiles 5, 7 and 8 all direct play on the Shield 2019.
    It plays profile 7 but doesn't report it.
- **Subtitles render on the Shield.** Styled ASS/SSA is drawn by libass (fonts,
  colours, positions). PGS and DVD image subtitles are drawn by ExoPlayer.
  External SRT and VTT files are loaded alongside the video. None of them force
  a burn-in transcode.
- **Frame-rate matching.** The TV switches to the video's rate, so 23.976 film
  plays at 23.976 Hz.
- **Trickplay scrubbing.** Left and right show the server's thumbnails and jump
  when you stop pressing. Holding the button accelerates.
- **Skip intro, credits, recap and previews** from Jellyfin 10.10+ media segments.
  Each can be set to "show a button", "skip automatically" or "off".
- **Playback panel** (the sliders icon while watching): speed from 0.5x to 2x,
  subtitle delay (per video), audio delay for lip sync (kept, since it depends on
  the TV and speakers), subtitle size and background. Subtitle delay works for
  SRT, VTT, PGS and DVD subtitles; styled ASS is timed by libass and isn't shifted.
- **Up Next** shows a countdown card at the credits and plays the next episode.
- **Playback info panel** says whether a title is direct playing, and if the
  server is converting it, why.
- **Live TV with a guide.** Every channel from the server's tuners and M3U lists,
  on a timeline with what's on now and later (channels without guide data say
  so). Up/down changes channel, left goes back to the last one, right lists every
  channel, long-press makes a favorite. Home gets an "On Now" row. HLS channels
  from internet lists are fetched straight from the provider, because the server
  can only pass them on by running ffmpeg.
- **Play on this TV from your phone.** While Shieldfin is open, it shows up in
  the Jellyfin phone app's "Play on" list: start something there and it plays on
  the TV, and the phone can pause, seek, stop, skip, change audio and subtitle
  tracks, change channel, adjust volume, send a message, or act as a D-pad.
- **On the Android TV home screen.** In-progress and next episodes go in the
  launcher's Play Next row, and a "Shieldfin" channel shows Continue Watching and
  Next Up. Selecting one opens Shieldfin straight into it. The rows update when
  Shieldfin loads its Home or finishes playing something (no background job).
- **Quick Connect sign-in.** Approve a code on your phone; no typing with the
  remote.
- **Fast browsing.** Images are requested at the exact size they're drawn, and
  BlurHash placeholders appear instantly while they load. Every screen keeps its
  focus and scroll position when you come back to it.

## Quickstart

1. Install JDK 21 and the Android SDK.
2. Clone, then create `local.properties` with `sdk.dir=/path/to/android-sdk`.
3. Build and install on your Shield (details below; set `SHIELD_ADDR` to its LAN address).
4. Open Shieldfin, enter your Jellyfin server address and sign in with Quick Connect.

## Build and install

Needs JDK 21 and the Android SDK (`local.properties` gives `sdk.dir`).

```sh
./gradlew :app:assembleRelease           # 20 MB, minified; use this on the TV
scripts/adb-shield install -r app/build/outputs/apk/release/app-release.apk
```

`scripts/adb-shield` drives the Shield at `SHIELD_ADDR` (its LAN `ip:port`,
for example `SHIELD_ADDR=192.0.2.50:5555`) through its own adb server on port 5038. That way it never
disturbs emulators or other tools on the default adb server.

## Testing

| What | How |
|---|---|
| Unit tests: device profile, frame-rate mode choice, BlurHash, segments | `./gradlew :app:testDebugUnitTest` |
| Local Jellyfin with generated test titles (4K HDR10 + DTS/TrueHD, ASS/SRT subtitles, 23.976/25/59.94 fps, a 3-episode show) | `tools/test-server/up.sh` (`down.sh` stops it). Jellyfin 12.2 by default; `JF_VERSION=10.11.11` for the old one. Localhost only, user `tester`/`test` |
| Headless Android TV emulator matching the Shield's 1080p UI | `scripts/tv-emulator`, then `scripts/emu-run shot.png` to build, install, launch and screenshot |
| What a real device can decode and pass through, without opening any screen | `./gradlew :app:assembleDebugAndroidTest`, install the test APK, then `adb shell am instrument -w -e class dev.gabeparra.shieldfin.CapabilitiesProbe dev.gabeparra.shieldfin.test/androidx.test.runner.AndroidJUnitRunner` and read the `CapabilitiesProbe` log |

Deep links open screens directly, for testing or from the TV home screen:
`shieldfin://item/<id>` and `shieldfin://play/<id>?t=<ms>`.

## Stack and architecture

A single-module Android app (`app/`). `data/` talks to the Jellyfin server through the Jellyfin SDK; `playback/` turns the device's real decoder, HDR and audio capabilities into a device profile and drives ExoPlayer; `ui/` is Compose for TV. Tests and dev tooling live in `app/src/test`, `scripts/` and `tools/`.

## Layout

```
app/src/main/kotlin/dev/gabeparra/shieldfin/
  data/       sessions, settings, server queries, image URLs
  playback/   device capabilities -> device profile, stream resolution, ExoPlayer setup,
              frame-rate switching, progress reporting, segments, trickplay, track mapping
  ui/         Compose for TV screens: auth, shell (navigation rail), home, library,
              details, player, search, settings
```

## Not done yet

- Music, photos, and collections browsing beyond box sets. Live TV recordings (DVR).
- An mpv player option for files ExoPlayer can't handle.
- Jellyseerr requests.

## License

MIT, see [LICENSE](LICENSE).
