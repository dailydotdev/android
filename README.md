<div align="center">
  <h1>daily.dev Android app</h1>
</div>
<br>

A small Kotlin app around [the webapp](https://daily.dev/). The pages are the webapp's; the app adds what a browser cannot: articles that open behind the post, native Google sign-in, push notifications, links, sharing and downloads.

## Getting started

You need JDK 17 or later and the Android SDK (API 36).

1. Put `google-services.json` in `app/`. Download it from the Firebase console, project settings, `dev.daily`. It is not in the repo.
2. Open the project in Android Studio, or run:

```
./gradlew :app:installDebug
```

A debug build opens https://daily.dev. To run it against another webapp:

```
./gradlew :app:installDebug -PbaseUrl=https://app.local.fylla.dev:5002/
```

Debug builds trust certificates installed on the device, so a local webapp can use its own.

### Checks

```
./gradlew :app:testDebugUnitTest :app:lintDebug
```

## How the page and the app talk

`res/raw/bridge.js` puts `window.DailyAndroid` on our own pages, never on an article's. The webapp side is `packages/shared/src/lib/nativeBridge.ts` in the `apps` repo.

- The page calls `DailyAndroid.postMessage(name, json)`, and asks `DailyAndroid.supports(name)` first.
- The app answers with events on `window`: `reading-state`, `reading-scroll`, `reading-link`, `native-auth`, `session-handoff`, `push-state`, `push-subscribe`.

Before version 26 this was a Trusted Web Activity, a Chrome window without a bridge, and members still use it. So the webapp must decide by the bridge (`isAndroidNative`), never by `?android=true`, which both send.

## Signing in through the browser

Some sign-ins only work in a real browser (GitHub), and members who update from the old app are signed in there. `Handoff.kt` opens `/android/handoff` in the browser, which returns a one-time code, and the page trades it for a session of the app's own. The page gets the code from the app, never from its address: anyone can make a link. The code is worthless without a secret the browser never sees.

The browser returns by itself only if it supports Auth Tab (Chrome 137 and later); otherwise the member taps a button.

Android checks that `daily.dev` links are ours by the signing key, so on a debug build approve them by hand:

```
adb shell pm set-app-links --package dev.daily 1 daily.dev
```

## Outside the repo

- **Google sign-in**: an Android OAuth client for `dev.daily` with the SHA-1 of every key the app is signed with (Play App Signing, upload, debug), in the Google Cloud project of `GOOGLE_SERVER_CLIENT_ID`. Without it Google falls back to the browser.
- **Push**: Firebase (FCM v1) credentials for Android on the OneSignal app `ONESIGNAL_APP_ID`. iOS uses the same app.
- **Links**: the Play App Signing fingerprint in https://daily.dev/.well-known/assetlinks.json.

## Release

Set the upload key in `~/.gradle/gradle.properties`:

```
dailyKeystore=/path/to/android.keystore
dailyKeystorePassword=
dailyKeyAlias=
dailyKeyPassword=
```

Raise `versionCode` and `versionName` in `app/build.gradle.kts`, then:

```
./gradlew :app:bundleRelease
```

The bundle is in `app/build/outputs/bundle/release`.
