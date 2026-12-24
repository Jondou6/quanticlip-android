# QuantiClip for Android 0.1

Record (the whole screen, with your microphone and the sound of other apps), Snap (screenshot markup) and Guide (step-by-step guides from screenshots), matching QuantiClip for iPhone and iPad. Android 10 or later, phones and tablets. No ads and no tracking. Recordings stay on the device unless the person chooses to save them to their own Dropbox, QuantiLink, Box or ShareFile; that is the only thing the internet permission is for.

## What is where

- `app/src/main/cpp`: the C++ shared with Windows, Mac and iPhone. `mp4fix.h` and `ccore.cpp` (crash repair and lossless trimming) are copied unchanged; `fmp4.h` writes the crash-safe fragmented MP4 while recording; `jni.cpp` connects it to Kotlin.
- `core`: the recorder (`ScreenRecorder`, `MovieWriter`), the foreground service and notification, the Quick Settings tile, file rules (`Plan`) and app state (`Store`).
- `markup`: drawing on pictures with undo, the same eight tools and look as QuantiMarkup.
- `guide`: PDF, Word and web page export.
- `cloud`: saving to Dropbox, QuantiLink, Box or ShareFile (see below).
- `connect` (at the top of the repo): the sign-in service for Box and ShareFile, a Cloudflare Worker with its own README.
- `ui`: the screens, theme (Inter, Quanti red), and QuantiClip's own line icons.
- `native-test`: checks the file writer, repair after a cut-off recording, and trimming, with real H.264 and AAC (`bash native-test/run.sh`, needs ffmpeg and g++).
- `app/src/androidTest`: `Tour` walks through Record, trim, Markup and Guide with made-up content and saves a picture of each screen; `RealRecording` makes a real 10-second screen recording, then checks it has pictures and sound, trims, and plays to the end.

## Saving to the cloud

"Save to" on the Record page sends every new recording to a folder on Dropbox, QuantiLink, Box or ShareFile. It is off until the person picks a service and signs in. On a TV the recording is then cleared off the TV, which has little room; on phones and tablets a copy stays. Either can be changed with "Keep a copy".

- A recording is always written to the device first, so a dropped connection can't harm it, and it needs that much room while it runs. Uploads wait while anything is being recorded.
- `Queue` keeps what is waiting on disk; WorkManager sends it in the background in pieces (8 MB, or what Box asks for) and carries on from the last piece after a lost connection or a restart.
- A file is cleared only when the service has all of it, its checksum matches the one worked out here, the file hasn't changed since, and it isn't open in the player (`mayClear`, `Cloud.clearSent`). Recordings sent by hand or shared are never cleared.
- `PhoneLink` signs a TV in from a phone: the TV shows a QR code for a small page it serves itself on the local network, and the code or key pasted there comes straight back, scrambled with a one-time key that is only in the QR code. No server of ours is involved.
- Sign-ins are encrypted with a key from the device's keystore (`Vault`).
- The Dropbox app key is `quanticlip.dropboxKey` in `gradle.properties`. It is QuantiCam's for now, so Dropbox's page says QuantiCam; QuantiClip needs its own app (scopes `account_info.read`, `files.metadata.read`, `files.content.read`, `files.content.write`) before release.
- Box and ShareFile need a secret that can't be kept in an app, so `Browser.kt` signs in through our own small service in `connect`. Only the ones named in `quanticlip.signInPlaces` are offered; none is until the service is up and registered with them. Their uploads have only been tested against stand-ins written from their documentation (`FakeOffice`).
- WeTransfer closed its API, and LimeWire documents none for storing files. On phones and tablets those apps work through Share.

To run the QuantiLink test against a real server, set `QUANTILINK_TEST_URL` and `QUANTILINK_TEST_KEY` before `./gradlew testDebugUnitTest`; use a test account.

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
