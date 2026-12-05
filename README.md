# LiteTube TV: a lightweight YouTube player for Android 4.4.4 TVs

Small remote-controlled app (Java, minSdk 19). **Videos**, **Shorts** and **Search**, no account. An optional **YouTube Data API key** makes browsing/search reliable.

## How it works now

* Browsing/search: the open-source **NewPipe extractor** library reads YouTube directly.
* Playback: a **native ExoPlayer** plays the real video + audio files. The TV's old WebView is no longer used.
* Only **H.264 video + AAC audio** are used, because old TV chips can decode those.
* Menu buttons in the player: **Quality** (144p-1080p), **Audio** (language), **CC** (captions).
* Audio defaults to the video's **original language**. Quality defaults to 480p and your last choice is remembered.
* If the TV cannot decode a quality, the app steps down automatically.
* No like / share / subscribe / comments.

## Honest limits

* **Not compiled or run by me.** The first GitHub build is the first real test. If it fails, copy the red error text.
* This is **unofficial** (not allowed by YouTube's terms) and YouTube changes things. When videos stop loading,
  rebuild with a newer extractor version: change `v0.27.1` in `app/build.gradle`.
* The TV has little memory (512 MB). Prefer 480p/720p; 1080p may stutter.
* Shorts is an approximation: a search for #shorts limited to 3 minutes or less.
* Some videos (age-restricted, members-only, region-blocked, live) will not play.

## Build (GitHub, no key needed)

1. Create a private GitHub repo and upload the **contents** of this folder (keep `.github/workflows/build-apk.yml`).
2. **Actions** tab -> **Build debug APK** -> **Run workflow**. Wait a few minutes.
3. Open the finished run -> **Artifacts** -> **LiteTube-debug-apk** -> unzip -> `app-debug.apk`.
4. TV: Settings -> Security -> Unknown sources ON, then install from USB stick / adb.

## Remote

| Where | Key | Action |
|---|---|---|
| Home | Left/Right/Down, OK | move / open |
| Player | OK | play/pause |
| Player | Left/Right | -10 s / +10 s |
| Player | Up/Down/MENU | show controls (Quality, Audio, CC buttons) |
| Shorts | Up/Down | previous / next Short |
| Player | Back | return |

## Troubleshooting

* "Could not load this video": check internet and the **TV's date and time** (a wrong clock breaks HTTPS).
* "Playback error ... HTTP 403": YouTube refused the stream; update the extractor version and rebuild.
* Out-of-memory crash while loading: use Search for shorter videos and report it.

## YouTube 403 "Sorry... automated queries" (fixed in this version)

YouTube was blocking the TV's own requests. Now:

* **Browse / search / Shorts** use the official YouTube Data API v3 when a key is built in
  (GitHub repo -> Settings -> Secrets and variables -> Actions -> secret `YOUTUBE_API_KEY`).
  Without a key, or if the quota (10,000 units/day, ~100 searches) is used up, it falls back to NewPipe, then to Piped servers.
* **Playback**: NewPipe first; if YouTube blocks it, the app asks Piped, then Invidious servers (same as the TV Cast phone page).
* The API key cannot play video, it only lists videos.
* In Google Cloud, restrict the key to "YouTube Data API v3". Anyone can extract a key from an APK.
