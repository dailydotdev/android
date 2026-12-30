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
./gradlew :shared:testDebugUnitTest :wear:testDebugUnitTest :wear:lintDebug
```

## How the page and the app talk

`res/raw/bridge.js` puts `window.DailyAndroid` on our own pages, never on an article's. The webapp side is `packages/shared/src/lib/nativeBridge.ts` in the `apps` repo.

- The page calls `DailyAndroid.postMessage(name, json)`, and asks `DailyAndroid.supports(name)` first.
- The app answers with events on `window`: `reading-state`, `reading-scroll`, `reading-link`, `native-auth`, `session-handoff`, `push-state`, `push-subscribe`, `brief-audio-state`.

Before version 26 this was a Trusted Web Activity, a Chrome window without a bridge, and members still use it. So the webapp must decide by the bridge (`isAndroidNative`), never by `?android=true`, which both send.

## Sharing to the app

`ShareActivity.kt` is daily.dev in the system share sheet. It bookmarks a link that is already on daily.dev, or opens the composer with it. To open it without another app:

```
adb shell "am start -n dev.daily/.ShareActivity -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'https://example.com/?a=1&b=2'"
```

## Briefings out loud

`BriefPlayer.kt` reads a briefing with the phone's text-to-speech engine (`Speech.kt`), and goes on with the phone locked (`BriefService.kt`). Android's speech can't be paused, so each passage is written to a sound file first and played from there. The page only gets its Listen button on a phone with an engine. Before Android 10 the phone can't tell the language of a text, and reads everything as English.

To try it on a debug build without a briefing, open the app and run:

```
adb logcat -s DailyBrief
adb shell am broadcast -n dev.daily/.BriefReceiver -a play
```

`pause`, `resume` and `state` work the same way. With `play`, `--es id other` replaces the brief and `--ez german true` reads a German one.

## Signing in through the browser

Some sign-ins only work in a real browser (GitHub), and members who update from the old app are signed in there. `Handoff.kt` opens `/android/handoff` in the browser, which returns a one-time code, and the page trades it for a session of the app's own. The page gets the code from the app, never from its address: anyone can make a link. The code is worthless without a secret the browser never sees.

The browser returns by itself only if it supports Auth Tab (Chrome 137 and later); otherwise the member taps a button.

Android checks that `daily.dev` links are ours by the signing key, so on a debug build approve them by hand:

```
adb shell pm set-app-links --package dev.daily 1 daily.dev
```

## Moving to a new phone

Google Play requires that a member who moves to a new phone is signed in there without a tap (Restore Credentials). While the member is signed in, `RestoreKey.kt` makes a key, which Google Play services takes to the next phone, with the backup or directly. On the first start there, before the first page, the app has the key sign a challenge of the API and gets a session of its own for it (`src/common/restoreKey.ts` in `daily-api`).

- A key ends with the session it was made in: signing out on the old phone before opening the app on the new one means signing in by hand.
- It works although `allowBackup` is off. The marker that a key was made here is in `noBackupFilesDir`, so that it never moves along.
- Android 9 and later, with Google Play services.
- The API only trusts the app as Google Play signs it. For a debug build, set `RESTORE_KEY_ORIGINS` of a local API to `android:apk-key-hash:` and the unpadded base64url SHA-256 of the debug certificate.

To test it on one emulator with Google Play and a screen lock: sign in on a debug build, use Backup App Data in Android Studio with the type Device to Device, reinstall the app, then Restore App Data.

## Widgets

Happening Now, Reading streak and Briefing (`DailyWidget.kt` and the three next to it) draw what `WidgetStore` has. The headlines need no session, so that widget loads them by itself every 30 minutes. The streak and the briefing come from `WidgetSync`, when a page opens and when the app is left; signing out clears them.

Never schedule work with WorkManager from a widget. When its queue is empty it disables one of its components, the system answers by updating every widget, and that schedules the work again.

## Buttons on a push

The API names a push's `category`, `type` and target in its data (`src/onesignal.ts` in `daily-api`; the names are in `shared/.../PushActions.kt`, and the iOS app has the same ones). `PushNotification.customize` turns that into a channel, a conversation for direct messages, and buttons that work without opening the app: `PushActionReceiver` hands a tap to `PushActionWorker`, which asks the API with the page's session. A reply to a direct message goes to the chat server itself (`ChatMessage.kt`).

Text is never sent twice. When it may not have arrived, a notification says so and brings the text back.

A debug build shows a push without OneSignal. The buttons are real: they act as whoever is signed in, on the target given.

```
adb shell "am broadcast -n dev.daily/.DebugPushReceiver --es category daily.comment --es type comment_reply --es targetId COMMENT_ID --es title 'New reply' --es body 'Nice post' --es link dailydev://posts/POST_ID"
```

To answer direct messages through another chat server, build with `-PapiUrl=http://10.0.2.2:5000/ -PchatUrl=ws://10.0.2.2:5280/ws`.

## Watch app

`wear` is the Wear OS app, for Wear OS 3 and later, with a tile and two complications. It is the counterpart of the Apple Watch app in the `ios` repo, so change the two together.

- **Public content** (Happening Now, the week's popular posts) comes straight from the API. The last answer is kept for when the watch is offline.
- **The member's own** (feed, streak, briefing, bookmarks) comes from the phone. `WatchSync.kt` in `app` sends a snapshot over the Wearable Data Layer whenever it changed, and only if there is a watch with our app. The session never goes to the watch.
- **Saving a post** on the watch leaves a data item for the phone, which makes the request, now or once it is back online. Signing out drops what is left.
- **Pushes** are mirrored by the system with their buttons. `WatchPush.kt` adds the ones that open the watch app.
- **Listening** plays speech from our own process (`SpeechOutput.kt`), not the speech engine's. Otherwise the buttons of headphones do not reach the app.

`WatchData.kt` in `shared` has what goes between the two. A member can have a new app on one side and an old one on the other, so only add to it.

To run it, start a Wear OS emulator (API 36), then:

```
./gradlew :wear:installDebug
```

With a phone connected too, name the device (`ANDROID_SERIAL=<device>`): the two apps share an id, so each replaces the other wherever it is installed.

A debug build can do without a phone:

```
adb shell am broadcast -n dev.daily/dev.daily.watch.SampleReceiver --es state signed_in
```

With a phone, both apps have to be signed with the same key, or they do not see each other.

## Outside the repo

- **Google sign-in**: an Android OAuth client for `dev.daily` with the SHA-1 of every key the app is signed with (Play App Signing, upload, debug), in the Google Cloud project of `GOOGLE_SERVER_CLIENT_ID`. Without it Google falls back to the browser.
- **Push**: Firebase (FCM v1) credentials for Android on the OneSignal app `ONESIGNAL_APP_ID`. iOS uses the same app.
- **Briefings out loud**: Play Console asks what the `mediaPlayback` foreground service of both apps is for (App content, Foreground service permissions).
- **Links**: the Play App Signing fingerprint in https://daily.dev/.well-known/assetlinks.json.

## Is a version healthy?

`Report.kt` sends what the page cannot, to Firebase with the version attached (project `devkit-prod`, BigQuery `analytics_399331280`). A debug build only prints it: `adb logcat -s DailyReport`.

- **Crashes and freezes**: Crashlytics, and Android vitals in Play Console.
- `page_shown` (`ms`) and `page_failed` (`reason`, `online`): whether the app got to a page, and how fast.
- `page_crashed` (`view`): the web view died under the app.
- `handoff` (`purpose`, `outcome`): `update` is the move from the old app. `opened` should end in `signed_in` or `signed_out`; `closed`, `failed` and `refused` are members who had to sign in again. `resumed` is Android opening the browser's page in the app, which sends it back to the browser.
- `sign_in_failed` (`code`, `reason`): Google sign-in on the phone, also when the browser then took over.
- `restore_key` (`outcome`, `reason`): `created` on a phone with a member, and `signed_in` on their next one. `refused` had signed out on the old phone; `failed` tries again on the next start or Retry.
- `push_moved` and `push_on` (`allowed`): who kept push after the update, and who turned it on.
- `bridge_missing` (`webview`): the phone's WebView is too old for the native features.
- `webview_too_old` (`webview`): it is too old for the site too, and the app asks to update it.

The page's own events carry `app_version = 'android'` for this app and the one before it. Tell them apart by `DailyAndroid/<version>` in `user_agent`.

## Release

Set the upload key in `~/.gradle/gradle.properties`:

```
dailyKeystore=/path/to/android.keystore
dailyKeystorePassword=
dailyKeyAlias=
dailyKeyPassword=
```

A bundle does not build without the key, or without the real `google-services.json`.

Raise `dailyVersion` in `gradle.properties`, then (this also sends Crashlytics the file that makes crash reports readable):

```
./gradlew :app:bundleRelease :wear:bundleRelease
```

The bundles are in `app/build/outputs/bundle/release` and `wear/build/outputs/bundle/release`. Both go to the same app in Play Console, the watch's to its Wear OS track. The version code of the watch app is the phone's plus `dailyWearVersionOffset`, as Google Play wants every bundle to have its own.
