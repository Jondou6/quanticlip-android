QuantiClip for Android 0.4.

New in 0.4: the sound stays in step with the picture in long meetings. Every half second the recording is checked against Android's own audio clock, and if the two have drifted more than 30 ms apart, a moment of silence is added or a few samples are left out. Works on Android TV with the remote. First build prepared for the Amazon Appstore (Fire tablets and Fire TV).


- Record: records the whole screen with your microphone (on by default) and app sound. Start and stop from the app, the notification or Quick Settings. Files are written in pieces every two seconds, so a crash or a dead battery keeps everything up to that point. Trim without re-encoding, save to your gallery, or share.
- Snap: mark up a screenshot with arrows, boxes, highlights, text, numbers, blur and crop, then share it.
- Save to: send recordings to your own Dropbox or QuantiLink folder instead of keeping them on the device. On a TV, sign in by scanning a code with your phone; each recording is cleared off the TV once the uploaded copy has been checked.
- Guide: turn pictures into a step guide and share it as a PDF, Word file or web page.

Tested: build, unit tests, and the crash repair and trim checks. The full UI tour (record, trim, markup, guide, share) runs on Pixel 7 phone and Pixel Tablet emulators. A real 10-second screen recording was saved and played back on real Pixel 8 (Android 14) and Pixel 6 (Android 13) phones in Firebase Test Lab.

Recording and playback were also checked on a real Hisense Android TV. Not yet tested on a real Fire tablet or Fire TV, or on a real Lenovo tablet. Saving to the cloud was tested with a pretend Dropbox and a real QuantiLink test server, not yet with a real Dropbox account or from a real TV.

A live GoToMeeting call was tested on iPhone, not yet on Android. Android doesn't let screen recorders capture the other people in most meeting apps; your own microphone is recorded, and is on by default.

Needs Android 10 or later. Recordings stay on your device unless you choose to save them to Dropbox or QuantiLink, which is the only thing the internet permission is used for.
