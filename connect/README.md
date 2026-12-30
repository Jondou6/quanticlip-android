# Sign-in service for Box and ShareFile

A small Cloudflare Worker for `connect.quantisuite.com`. Box and ShareFile give access only to an app that knows its client secret, which can't be kept in an app, so it is kept here. People sign in on Box's or ShareFile's own page; the result waits here until the device that asked picks it up, ten minutes at most, and is then gone. Afterwards the device comes back only to renew or end its access. Recordings go straight from the device to Box or ShareFile, never through here. `worker.js` starts with how it works.

    npm ci
    npm test        # against pretend Box and ShareFile servers

## Putting it up

1. Register QuantiClip:
   - Box: a custom app with User Authentication (OAuth 2.0) in the [developer console](https://app.box.com/developers/console), allowed to read and write all files and folders, with the redirect address `https://connect.quantisuite.com/back/box`.
   - ShareFile: an [API key](https://api.sharefile.com/apikeys) with the redirect address `https://connect.quantisuite.com/back/sharefile`.
2. `npx wrangler login`, then `npx wrangler deploy`, in the Cloudflare account that has quantisuite.com. It makes the `connect` address by itself.
3. Set what Box and ShareFile gave, as secrets: `npx wrangler secret put BOX_CLIENT_ID`, then `BOX_CLIENT_SECRET`, `SHAREFILE_CLIENT_ID` and `SHAREFILE_CLIENT_SECRET`. They can also be typed in under the Worker's Settings in the Cloudflare dashboard. Until a service has both of its own, its page says it isn't ready.
4. Name the ones that are ready in `quanticlip.signInPlaces` in `gradle.properties`, so the app offers them.
