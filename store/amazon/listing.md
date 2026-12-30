# QuantiClip on the Amazon Appstore

Prepared for the chief-of-staff agent, which does the submission. Nothing here has been submitted.

Amazon closed its Appstore on ordinary Android phones on Aug 20, 2025, so this listing reaches **Fire tablets and Fire TV** only.

## App file

- The signed APK from the GitHub release `android-v0.4`: `QuantiClip-0.4.apk`, package `com.quantisheet.quanticast`.
- It is signed with the same key as the Google Play and test builds. The SHA-256 starts `A7:B5:15:CB`.
- It needs Android 10 or newer (minSdk 29). That means Fire OS 8 or newer: Fire tablets from 2022 on, and the newer Fire TV devices.
- Amazon leaves older Fire OS 7 devices out by itself, because they run Android 9.
- It does not run on Vega OS.
- Device support to choose: Fire tablets (Fire OS 8) and Fire TV (Fire OS 8). Exclude Vega OS.

## Not tested yet

- Not tested on a real Fire tablet or Fire TV. It was tested on:
  - a Hisense Android TV (recording, playback and the remote);
  - Pixel 8 and Pixel 6 in Firebase Test Lab (a recording saved and played back);
  - phone, tablet and TV emulators.
- Fire OS may limit screen recording or capturing other apps' sound. Before staff rely on it, someone should test it on one real Fire device.

## Text

**Title:** QuantiClip

**Short description** (Fire TV shows the first 200 characters):
Record your screen with your voice, mark up screenshots, and turn a few pictures into a step-by-step guide. Recordings stay on your device unless you choose where to save them.

**Long description:**
QuantiClip is the screen recorder from the Quanti suite, made for real work: meetings, walkthroughs and quick how-tos.

Record
- Record everything on your screen, in every app, until you stop.
- Your microphone is on by default, so your voice is in the recording.
- Recordings are written safely as they go, so a crash or a dead battery doesn't lose them.
- Trim the start and end, save to your gallery, or share.

Snap
- Mark up any screenshot with arrows, boxes, text, highlights and numbered steps.
- Blur anything private before you share it.

Guide
- Turn screenshots into a step-by-step guide.
- Mark the spot to tap on each step, add a line of text, and share it as one picture.

Save to
- Keep recordings on the device, or send them to Dropbox or QuantiLink.
- On a TV, you sign in with your phone, so there's no typing on the remote.

Works with a touch screen or a TV remote.

Phone calls, and the other people in most meeting apps, aren't shared with screen recorders by Android, and some apps hide protected video. Your own microphone is still recorded.

**Product feature bullets:**
- Screen recording with your microphone on by default
- Crash-safe recordings you can trim, save and share
- Screenshot markup: arrows, boxes, text, numbers, highlight and blur
- Step-by-step guides made from screenshots
- Save to the device, Dropbox or QuantiLink, and works with a TV remote

**Keywords:** screen recorder, screen recording, record meeting, screenshot, markup, annotate, blur, step guide, how-to, tutorial, Quanti

**Category:** Productivity

**Content rating:** No mature content. It does not collect location. Recordings leave the device only if the person connects a service under Save to. Users don't talk to each other in the app.

## Privacy

- **Privacy policy:** https://quantisheet.com/quanticlip/privacy
  - Before submitting, check that the version covering Save to is live there. The earlier one says nothing is ever sent.
- What the app uses, and why:
  - **Microphone:** records your voice with the screen. You can turn it off with a switch.
  - **Screen capture:** Android asks every time a recording starts.
  - **Notifications:** shows the recording control while a recording is running.
  - **Internet:** used only when you pick Dropbox or QuantiLink under Save to. Recordings go straight from the device to the service you chose. Dropbox recordings never reach us. QuantiLink is our own service, so recordings saved there are sent to us.
- **Amazon's privacy questionnaire:** answer Yes to collecting user data, because recordings can be saved to QuantiLink, which we run.
  - Collected, for app functionality: videos, voice or sound recordings, files and docs (file names), and user IDs (the QuantiLink access key).
  - Transferred to a third party: No. Recordings go to Dropbox only when the person chooses it, which Amazon leaves out.
- No ads. No analytics. No accounts. No in-app purchases.

## Images (in this folder)

| Amazon asks for | File |
|---|---|
| Small icon 114×114 PNG (transparent) | `icon-114.png` |
| Large icon 512×512 PNG (transparent) | `icon-512.png` |
| Tablet screenshots, 3 to 10 (2560×1600) | `tablet/1-record.png` … `tablet/5-save-to.png` |
| Promotional image 1024×500 (optional) | `promo-1024x500.png` |
| Fire TV app icon 1280×720, not transparent | `firetv-icon-1280x720.png` |
| Fire TV screenshots, 3 to 10 (1920×1080, 24-bit) | `firetv/1-record.png` … `firetv/5-save-to.png` |
| Fire TV background 1920×1080, not transparent | `firetv-background-1920x1080.png` |

- The screenshots come from the automatic test run on the Android tablet and TV emulators.
- They show the sample recording and the made-up "Bid Desk" screen. No real customer data appears in them.

Amazon's requirements: https://developer.amazon.com/docs/app-submission/add-store-listing-information.html
