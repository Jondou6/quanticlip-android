# QuantiClip for Android 0.1

Record (the whole screen, with your microphone and the sound of other apps), Snap (screenshot markup) and Guide (step-by-step guides from screenshots), matching QuantiClip for iPhone and iPad. Android 10 or later, phones and tablets. No account, no ads, no tracking, and no internet permission.

## What is where

- `app/src/main/cpp`: the C++ shared with Windows, Mac and iPhone. `mp4fix.h` and `ccore.cpp` (crash repair and lossless trimming) are copied unchanged; `fmp4.h` writes the crash-safe fragmented MP4 while recording; `jni.cpp` connects it to Kotlin.
- `core`: the recorder (`ScreenRecorder`, `MovieWriter`), the foreground service and notification, the Quick Settings tile, file rules (`Plan`) and app state (`Store`).
- `markup`: drawing on pictures with undo, the same eight tools and look as QuantiMarkup.
- `guide`: PDF, Word and web page export.
- `ui`: the screens, theme (Inter, Quanti red), and QuantiClip's own line icons.
- `native-test`: checks the file writer, repair after a cut-off recording, and trimming, with real H.264 and AAC (`bash native-test/run.sh`, needs ffmpeg and g++).
- `app/src/androidTest`: `Tour` walks through Record, trim, Markup and Guide with made-up content and saves a picture of each screen; `RealRecording` makes a real 10-second screen recording, then checks it has pictures and sound, trims, and plays to the end.

## Building

GitHub Actions does it (`.github/workflows/android.yml`): every push builds, runs the C++ and unit checks, and runs both tests on a phone and a tablet emulator. The pictures and the recording are under the run's Artifacts. A tag `android-v0.1` also makes the signed `QuantiClip-0.1.apk`, `QuantiClip-0.1.aab` and the source zip.

On a computer with Android Studio: open this folder and run, or `./gradlew assembleDebug`.

## Secrets

| Secret | What goes in it |
|---|---|
| `ANDROID_KEYSTORE_B64` | The upload keystore (`.jks`), base64 on one line |
| `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` | Its passwords and key name |
| `FIREBASE_SA_KEY` | A Google Cloud service account key (JSON) with the Firebase Test Lab Admin role |
| `FIREBASE_PROJECT_ID` | The Firebase project ID |

Without the keystore the release is signed with the debug key: fine for installing directly, not accepted by Google Play. Run the workflow by hand with "firebase" ticked to run the real recording on physical phones in Firebase Test Lab.

## What Android doesn't allow

- Each recording starts with Android's own question, and stops if the phone is locked.
- Sound from other apps is recorded only if they allow it. Phone calls, and the other people's voices in most meeting apps, are never shared with other apps; the microphone still records your side.
- Guides can't be made automatically from taps in other apps, as on Windows and Mac, because that needs Accessibility access, which Google Play limits.
