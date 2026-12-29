# Release guide

Run these in PowerShell, in `C:\GitHub\android-video-player`. Replace `1.13` with your new version.

1. **Raise the version** in `app\build.gradle.kts`: add 1 to `versionCode` (always) and set `versionName` (e.g. `"1.13"`).
2. **Build.** It must end with `BUILD SUCCESSFUL`.
   ```
   .\gradlew.bat assembleRelease
   ```
3. **Save to GitHub.** If `git status` lists `keystore.properties` or a `.jks` file, stop: never commit those.
   ```
   git status
   git add -A
   git commit -m "v1.13: what you changed"
   git push
   ```
4. **Publish**, then delete the copied APK.
   ```
   copy app\build\outputs\apk\release\app-release.apk sharp-player-v1.13.apk
   gh release create v1.13 sharp-player-v1.13.apk --title "v1.13" --notes "What changed."
   del sharp-player-v1.13.apk
   ```
5. **Install on the phone.** Download the APK from the
   [releases page](https://github.com/NGJHD/android-video-player/releases) (sign in to GitHub, the repo is private) and open it.
   Install over the old version; settings and positions are kept.

## If it goes wrong

| Problem | Fix |
|---|---|
| "App not installed" | `versionCode` was not raised, or the APK was signed with a different key. |
| Only `app-release-unsigned.apk` appears | `keystore.properties` is missing. Restore it and the `.jks` from OneDrive `Files\Archive\Signing Keys\Sharp Player (android-video-player)`. |
| `SDK location not found` | Set `ANDROID_HOME` to `C:\Users\ngjhd\AppData\Local\Android\Sdk`. |
| Release tag already exists | Use a new version number. |
