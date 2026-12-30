> **Read `STANDARD.md` first** (the owner's standing rules for every project; not in this repo).

# Sharp Player (Android)

The owner's replacement for MX Player, made because MX Player cannot sharpen video. Everything they do not use was left out.
Sideloaded on a Galaxy Z Fold 7 (Android 17), and shared with friends, so it must also work on other phones. Not on Play.
Public repo `NGJHD/android-video-player`: nothing personal in docs, screenshots or commits.
Typical videos: 720p and 1080p `.mkv`/`.mp4` with AC3 or DTS sound, SRT or ASS subtitles, and some small odd-sized clips.

## Requirements (from the owner)

**Sharpening**
- Unsharp mask and CAS, each with its own slider, usable together (defaults 75% and 50%, so a fresh install sharpens).
  Live, also when paused. Hold to compare, Cancel, on/off switch.
- Those two sliders are set for 1080p and must mean the same on every video. Never scale them behind the scenes.
- Videos that are enlarged to fit the screen get an automatic Strength and Radius on top, from the enlargement, not the
  resolution. Two sliders set how strongly each reacts (defaults 50% and 7%). The aim: set everything once, never touch it
  per video.

**Player**
- What is on screen when the finger lifts after a drag is the frame that stays: no jump.
- Switching HW/SW or sharpening must not make the seek bar or play button flicker.
- Auto crop: one fixed crop per video, before Fit. Only bars that are pure black (not dark grey) in the whole video.
- Brightness: the last level set in the app, for every video, ignoring the phone's.
- Rotate cycles Auto (follows the tilt even with the phone's auto-rotate off), Landscape, Portrait, until the app is closed.
- Fit cycles Fit, Crop, Stretch, 100% (one video pixel is one screen pixel, so no automatic Strength and Radius).
- Loop and that mode are remembered, for every video. Speed and mute are not.
- Hold plays at 2x until released. Its label fades after a second: nothing may stay over the picture.
- Subtitle font size, margin and offset. The size on screen must match the setting everywhere.
- Prefer immediate actions to pop-ups (Fit just cycles). Toolbar buttons are grouped by purpose, each
  group in a visible box: put a new one in its group. Toggles say what they did in a toast.

**Library**
- Folders, then videos. Long press starts multi-select; Exclude and Delete (red) as words in the top bar.
- Resume strip at the bottom: black, translucent and blurred, edge to edge at the sides, with a gap below.

**Left out on purpose:** search, network streams, music, background play, picture-in-picture, screen lock, sharing, cutting,
bookmarks, equalizer, playlists, A-B repeat, sleep timer.

## How it works

- Media3 ExoPlayer decodes on the phone's hardware (or Android's software decoders in SW mode).
- With sharpening on, frames go through a GL pipeline: scale to screen size, then one shader with both sharpeners.
  With it off, the pipeline is not built at all, to save battery.
- FFmpeg (the nextlib library) decodes AC3/DTS, plays formats Android cannot (without sharpening), and opens damaged files.
- Settings and positions are in `SharedPreferences`. No network access, no accounts.

## Code (`app/src/main/java/app/sharpplayer/`)

| File | Role |
|---|---|
| `MainActivity.kt` | Library: folders, videos, multi-select, delete, sort, resume strip, settings page |
| `PlayerActivity.kt` | Player logic: opening, seeking, sharpening on/off, subtitles, crop, brightness, screenshot |
| `PlayerScreen.kt` | Player UI: toolbar, panels, gestures |
| `Sharpen.kt` | The shader, and the automatic strength and radius |
| `Renderers.kt` | Which decoder plays what, paused redraw, subtitle offset |
| `DamagedFiles.kt` | Reopening damaged files with FFmpeg, and ASS subtitles in them |
| `AutoCrop.kt` | Finding black bars |
| `VideoLayout.kt` | Size and position of the picture: Fit, Crop, Stretch, 100%, auto crop |
| `Store.kt` | Video list, sorting, SRT files, frame rate, saved settings |

## Read next

- `BUILD_NOTES.md`: build and test commands, and traps already hit. Read before changing playback, sharpening or seeking.
- `RELEASE_GUIDE.md`: publishing a version.
- `THIRD-PARTY-NOTICES.md`: the source is MIT, but the APK is GPL v3 because of nextlib. Update it when adding a library.

Other sessions share this PC's emulators and adb server: always use `adb -s <serial>`, never `adb kill-server`.
Never test Delete on the owner's phone.
