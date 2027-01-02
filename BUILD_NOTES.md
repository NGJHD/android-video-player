# Build notes

## Build

- `gradlew assembleRelease` -> `app/build/outputs/apk/release/app-release.apk`. A first build is slow: do not put a timeout on it.
- Raise `versionCode` for every version. Release uses R8 and is arm64 only (17 MB).
- For an emulator: `gradlew assembleRelease -Pemulator` adds x86_64 with the same code. Build again without it before shipping.
- Signing: `sharpplayer.jks` + `keystore.properties` (gitignored, backed up by the owner).
- nextlib's version prefix must equal the Media3 version. It needs Kotlin 2.2+. It is GPL-3.0, see `THIRD-PARTY-NOTICES.md`.
- After updating a library, test sharpening and AC3/DTS on the **release** build: both use names R8 could strip (`proguard-rules.pro`).

## Playback traps (each was a real bug)

- **Video freezes with sharpening on:** `RedrawableRenderer` must set `setEnablePlaylistMode(true)`. Without it only *late* frames
  are shown, so a slow emulator looks fine and a fast phone freezes. Always test sharpening with a tiny clip (320x180, 10 fps).
- Media3 builds the GL pipeline only if effects are set before `prepare()`. So turning sharpening on, and off when the panel
  closes, replaces the player. That takes a moment and resets the duration to unknown: keep showing the old position and
  duration until the new one is known, and stop listening to the old player first, or the UI flickers.
- Never change the effects on a resize: a paused picture ends up clipped or black. Frames are always rendered at the "Fit" size
  (`setFixedSize`) and the display scales them. A new screen size replaces the player, and so does switching to or from 100%.
- Slider changes on a paused frame need `VideoFrameProcessor.REDRAW` plus the replayable cache (`Renderers.kt`). Only when paused
  and READY; otherwise remember it (`redrawWhenReady`).
- `onVideoSizeChanged` reports the size *after* effects. Take the aspect ratio from the track format.
- Dragging uses ExoPlayer's scrubbing mode with exact seeks. Showing keyframes is faster but the picture jumps on release.
  No extra seek on release if the frame is already showing.
- Save positions in `onPause`: `onStop` can come seconds late.
- If effects fail: one retry, then play without sharpening. Untested, it cannot be triggered on demand.

## Decoders and files

- Media3 effects only work with MediaCodec video, so FFmpeg video (e.g. 10-bit H.264) cannot be sharpened. SW uses Android's own
  software decoders, which can. MX's HW and HW+ are the same thing here. Do not use nextlib's `NextRenderersFactory`.
- HW/SW picks the decoder, not the file reader. Media3's readers give up when the index points past the end (a cut-short `.mkv`),
  so `PlayerActivity` retries with FFmpeg's reader. A cut-short `.mp4` cannot be opened by anything.
- FFmpeg's reader delivers ASS raw. Media3's `TextRenderer` claims it but cannot read it, so `RawAssRenderer` must come first.

## Sharpening

- Stronger than standard on purpose: unsharp up to 6x, CAS up to 3x past AMD's maximum, before the automatic strength.
- Judge a change by how many pixels *visibly* change (difference above 8 of 255), at 1080p, 720p and 480p, and look at it. A two-pass
  Lanczos method gained "fine detail" on paper, was invisible in use, and was removed after 1.7.
- Emulators show midtones slightly darker with sharpening on (125 vs 137 of 255). The Fold 7 does not: ignore it.

## Interface

- Subtitles: `setApplyEmbeddedFontSizes(false)`, or ASS tracks ignore the font slider and shrink with the view. Test with an ASS
  track too (`ffmpeg -c:s ass`): SRT does not show the problem.
- The subtitle panel is at the top (left on short screens), so that the subtitle stays visible at its real size and margin.
- Offset box: Compose has no signed number keyboard, so `InterceptPlatformTextInput` adds the flag.
- Rotation on large screens: stock Android ignores orientation requests there (`adb shell wm set-ignore-orientation-request false`
  to test). The Fold 7 allows them.
- Auto crop: 40 frames, once per file, then remembered. On the inner screen a wide film is limited by width, so nothing visibly changes.
- A `LazyColumn` with keys stays at the same item when the order changes, so sorting must scroll to the top. Test lists with more
  videos than fit on the screen.
- Folder delete: direct with all-files access. Otherwise `createDeleteRequest`, where Android asks a second time.

## Testing

- **Android 17 emulators crash without `-feature Minigbm`** (the graphics driver aborts while sampling colours behind system bars).
  Also use `-gpu swiftshader_indirect -read-only -no-snapshot` to leave the GPU and the saved AVD alone.
- Used: `s23plus_api37` and `fold_api36`, with `wm size 1968x2184; wm density 374` (inner screen) and `1080x2520`, `420` (cover).
- `google_apis` images allow `adb root`, to set the release app's preferences in tests.
- Taps in a double tap need about 80 ms between them; under 40 ms is ignored. `uiautomator dump` often fails during playback: pause
  first. Check whether the controls are showing before tapping.
- Two emulators at once are slow: finding bars can take 25 s. Seen a few times on Android 17, only just after a reinstall: the UI
  stops repainting, with or without sharpening. Restarting the app fixes it.
- Videos worth making with ffmpeg: AC3, DTS and AAC sound; 10-bit; cut short (truncate the file); bars that change halfway; dark grey
  bars; 480p, portrait and square; subtitles numbered per second, to check seeking and offset.

**Confirmed by the owner on the Fold 7:** playing with sharpening, rotation on the inner screen, no colour shift.
**Never tested:** HDR, battery use.
