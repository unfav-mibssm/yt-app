# LiteTube TV: a lightweight YouTube browser/player for Android 4.4.4 TVs

A small, standalone, remote-controlled app (Java, **no AndroidX, no third-party libraries**, minSdk 19).
Two sections, **Videos** and **Shorts**, plus **Search** with the TV's on-screen keyboard.

> **Honest status:** this project was written and statically checked (XML, resource references, Java
> syntax) but **it has not been compiled by Gradle and has not been run on a real TV or emulator.**
> The first GitHub Actions run is the first real build. If it fails, open the failed run, copy the
> red error text and fix/ask for a fix. Whether playback works on *your* TV depends on its WebView (see below).

---

## How playback works (and its limits)

* **Browse/search:** official **YouTube Data API v3** (free key, see Step 1).
* **Playback:** YouTube's official **embedded IFrame player** inside a `WebView`, with the web
  player's own controls turned off. The app draws its own TV controls and drives the player with the
  official IFrame API. No streams are downloaded, extracted or decrypted.
* **Biggest risk:** Android 4.4.4 ships an old Chromium (about v30-33) in its WebView, and YouTube's current
  player may refuse to start in it. If that happens the app shows a clear message after ~30 s, and pressing
  **OK** hands the video to the **YouTube app or a browser** installed on the TV (if any).
* If the TV can update "Android System WebView" (Google Play on the TV), do that. A newer WebView makes playback much more likely.

| Feature | Status |
|---|---|
| Play / pause, ±10 s, seek bar, title, back | Implemented via IFrame API |
| Quality (360p-1080p) | **Not offered.** The IFrame API no longer lets apps force a quality; YouTube picks automatically. No fake options are shown. |
| Captions on/off + language list | **Experimental.** Uses the player's undocumented `captions` module; the list shows only what the player reports. If none are reported you get a message. |
| Audio-track selection | **Not possible** with the IFrame player (no API). Not shown. |
| Shorts | YouTube has **no official Shorts API**. The feed = recent short videos matching `#shorts`, kept only if 3 min or less and embeddable. It is a close approximation, not YouTube's real Shorts feed. Plays in a 9:16 window. |
| Some videos | Videos whose owners disable embedding cannot be played (they are filtered out of lists; if one slips through you get a message). |

---

## Step 1 - Get a free YouTube API key (about 5 minutes, phone or computer)

1. Go to <https://console.cloud.google.com/> and sign in with a Google account.
2. Top bar -> project drop-down -> **New project** -> name it `litetube` -> **Create**.
3. Menu -> **APIs & Services** -> **Library** -> search **YouTube Data API v3** -> **Enable**.
4. **APIs & Services** -> **Credentials** -> **Create credentials** -> **API key**. Copy it.
5. (Recommended) click the key -> **API restrictions** -> *Restrict key* -> tick only **YouTube Data API v3** -> Save.

**Free quota:** 10,000 units per day, no credit card needed. A *search* costs 100 units (about 100
searches/day), a Videos or Shorts page costs 1-101 units. The app caches results on the TV for
30-60 minutes to save quota. When it is used up you see "Today's free YouTube quota is used up"; it resets at midnight Pacific Time.

## Step 2 - Create the GitHub repository

1. Create a free account at <https://github.com>.
2. Click **+** -> **New repository** -> name `litetube-tv` -> keep it **Private** -> **Create repository**.
3. Unzip `LiteTubeTV.zip`. On the repository page click **uploading an existing file**, then drag in the
   **contents** of the `LiteTubeTV` folder (`app`, `build.gradle`, `settings.gradle`, `gradle.properties`, `README.md`, ...).
   `settings.gradle` must end up at the top level of the repository, not inside another folder.
4. **Hidden folder warning:** folders starting with a dot (`.github`) are often skipped when dragging.
   Check that `.github/workflows/build-apk.yml` exists in the repo. If not: **Add file -> Create new file**,
   type `.github/workflows/build-apk.yml` as the name (typing the slashes creates the folders), paste the
   contents of that file from the ZIP, and **Commit**.

## Step 3 - Give GitHub your API key (as a secret)

Repository -> **Settings** -> **Secrets and variables** -> **Actions** -> **New repository secret**
Name: `YOUTUBE_API_KEY`  Value: your key -> **Add secret**.

(Alternative: skip this and type the key on the TV later - press **MENU** on the home screen, or press OK
on the "No YouTube API key" message. Typing 39 characters with a remote is tedious, so the secret is easier.)

Note: the key ends up inside the APK. Keep the APK private and keep the key restricted to the YouTube Data API.

## Step 4 - Build the APK

* Every push to `main`/`master` builds automatically, **or**
* **Actions** tab -> **Build debug APK** -> **Run workflow** -> **Run workflow**.

Wait 3-6 minutes for the green tick.

## Step 5 - Download the APK

Actions -> click the finished run -> scroll to **Artifacts** -> **LiteTube-debug-apk**. It downloads as a ZIP;
unzip it to get `app-debug.apk`.

## Step 6 - Install on the Android 4.4.4 TV

1. On the TV: **Settings -> Security -> Unknown sources -> ON**.
2. Pick one:
   * **USB stick:** copy `app-debug.apk` to a FAT32 stick, plug it into the TV, open it with a file manager app, tap Install.
   * **Network (adb):** enable *Developer options -> USB/ADB debugging*, then on a computer:
     `adb connect <TV-IP>:5555` and `adb install -r app-debug.apk`.
   * **Downloader/"Send Files to TV"-type apps** also work.
3. Launch **LiteTube TV** from the apps list (or the TV launcher if it supports leanback apps).

## Using the remote

| Where | Key | Action |
|---|---|---|
| Home | Left/Right/Down | move between tabs and thumbnails; **OK** selects |
| Home | MENU | enter/change the API key |
| Search | (keyboard opens by itself) | type, press the keyboard's search/enter key; Back closes the keyboard; Down moves to the results |
| Player (controls hidden) | OK | play/pause |
| Player (controls hidden) | Left / Right | rewind / forward 10 s |
| Player (controls hidden) | Up / Down | show controls (in Shorts: previous / next Short) |
| Player (controls visible after Up/Down/MENU) | arrows | move between seek bar and buttons; Left/Right on the seek bar scrubs |
| Player | Back | return to the list |
| Player | media keys | play/pause, ±10 s (and next/previous Short if your remote has them) |

Controls hide by themselves after 4 s. A small pause icon appears in the corner while paused.

## Troubleshooting

* **Build fails on GitHub:** open the failed run -> the red step -> copy the error. Most common causes: the
  files were uploaded into a sub-folder (so `settings.gradle` is not at top level), or the workflow file is missing.
* **"No YouTube API key set":** do Step 3 and rebuild, or press MENU on the home screen and type the key.
* **"YouTube Data API v3 is not enabled":** repeat Step 1 part 3 for the same project the key belongs to.
* **"Could not reach YouTube" / secure connection errors:** **set the TV's date and time correctly.** Old TVs
  with a wrong clock reject every HTTPS certificate. Also check the network.
* **Black screen then "YouTube's player did not start":** the TV's WebView is too old. Try updating
  *Android System WebView*; otherwise press OK on that message to use the YouTube app/browser, if installed.
* **"Not allowed outside YouTube" (errors 101/150/152/153):** that video's owner blocked embedding. Pick another.
* **No keyboard on Search:** install a keyboard app (e.g. Gboard) and enable it in Settings -> Language & input, or plug in a USB keyboard.
* **Choppy playback:** old hardware often cannot decode HD. YouTube chooses the quality; this app cannot force a lower one.

## Project layout

```
.github/workflows/build-apk.yml   GitHub Actions: JDK 17 + Android SDK 33 + Gradle 7.6.4, assembleDebug, uploads the APK
build.gradle / settings.gradle    AGP 7.4.2 (supports minSdk 19), no wrapper jar needed (the workflow installs Gradle)
app/build.gradle                  minSdk 19, targetSdk 19, compileSdk 33, no dependencies
app/src/main/assets/player.html   IFrame-API page loaded in the WebView (ES5 only)
app/src/main/java/com/example/ytlite/
  MainActivity      Videos / Shorts tabs          SearchActivity   keyboard + results
  PlayerActivity    WebView player + TV controls  YouTubeApi       Data API client + disk cache
  ImageLoader       thumbnail cache               Http             HTTPS with TLS 1.2 enabled for API 19
  IconButton, RatioImageView, VideoAdapter, UiScale, Config, LiteApp, BaseActivity, VideoItem
```

To rename the app, edit `app_name` in `app/src/main/res/values/strings.xml`.
