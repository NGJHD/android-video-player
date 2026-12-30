# Sharp Player

![Sharp Player: the library, a video playing, and the sharpening panel](docs/screenshot.jpg)

A video player for Android that sharpens the picture while it plays. It is made for watching the films and clips already on
your phone, with the controls you would expect and nothing you have to sign in to.

- **Live sharpening.** Two methods (unsharp mask and CAS), each with its own slider. Hold a button to compare with the original.
- **Made for small videos too.** 480p and 720p get an automatic boost, depending on how much they are enlarged to fit the screen.
- **Auto crop.** Black bars that are part of the video are found and removed.
- **AC3 and DTS sound**, which many phones cannot play by themselves.
- **Subtitles.** SRT and ASS, inside the video or next to it, with font size, margin and offset.
- **Opens damaged files**, such as an `.mkv` download that was cut short.
- **Private.** No ads, no accounts, and no internet permission: the app cannot go online.

## Usage

### What you need

- Android 11 or later
- A 64-bit ARM phone, which is nearly every phone from recent years

### Installing

1. On your phone, download **`sharp-player-vX.Y.apk`** from the [latest release](https://github.com/NGJHD/android-video-player/releases/latest)
   and open it.
2. Android asks to allow installing apps from your browser or file manager. Allow it. If Play Protect warns that it does not
   know the app, choose to install anyway: it is not from the Play Store.
3. Open Sharp Player and allow access to your videos.
4. Optional: in the app's settings (the gear), turn on **Load .srt files next to videos**. Android calls this "all files access".

To update, install a newer version over the old one. Your settings are kept.

### Watching

| Do this | To |
|---|---|
| Tap | Show or hide the controls |
| Double tap left, middle, right | Go back 10 seconds, pause, go forward 10 seconds |
| Drag sideways | Seek |
| Drag up or down on the left, on the right | Change brightness, volume |
| Hold | Play at double speed |

Tap **Sharpen** to adjust the picture. Set *Unsharp mask* and *CAS* with a 1080p video, then *Strength* and *Radius* with a smaller
one. After that, every video gets the right amount by itself.

In the list of folders or videos, press and hold to select several, then exclude or delete them. **Delete is permanent.**

### Good to know

- **HW** uses the phone's video chip, **SW** its processor. Try SW if a video looks wrong.
- 10-bit H.264 and a few other formats play, but cannot be sharpened.
- Sharpening uses some extra battery. Switched off, it uses none.
- HDR videos have not been tested.

## For Developers

**Stack:** Kotlin, Jetpack Compose, Media3 ExoPlayer with a custom OpenGL shader, and FFmpeg through
[nextlib](https://github.com/anilbeesetti/nextlib). About 2,300 lines.

```
gradlew assembleDebug                  debug build, for phones and emulators
gradlew assembleRelease                needs your own keystore.properties to be signed
gradlew assembleRelease -Pemulator     the release code, also for x86_64 emulators
```

There are no automated tests. `BUILD_NOTES.md` describes how changes are tested on emulators.

| File | What is in it |
|---|---|
| `CLAUDE.md` | What the app must do, how it works, and what each source file is for |
| `BUILD_NOTES.md` | Building, testing, and the traps already hit |
| `RELEASE_GUIDE.md` | Publishing a version |

### License

The source code is MIT, see `LICENSE`. The APK also contains FFmpeg and nextlib, so the app as a whole is under the GPL v3. See
`THIRD-PARTY-NOTICES.md`.

The screenshot shows [Big Buck Bunny](https://peach.blender.org) and [Sintel](https://durian.blender.org), © Blender Foundation, CC BY 3.0.
